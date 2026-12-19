const $ = (selector) => document.querySelector(selector);
const dialog = $("dialog");
const player = $("video");
const quality = $("#quality");
const api = "/api/videos";
const names = {
    QUEUED: "В очереди",
    AVAILABLE: "Получено из Kafka",
    PROCESSING: "Обработка",
    READY: "Готово",
    FAILED: "Ошибка",
};
let videos = [],
    filter = "all",
    selected,
    hls,
    previous;

function element(tag, text, className = "") {
    const node = document.createElement(tag);
    node.className = className;
    node.textContent = text;
    return node;
}

async function request(path, method = "GET", body, headers = {}) {
    const response = await fetch(path, { method, body, headers: { "X-StreamForge": "1", ...headers } });
    if (!response.ok) {
        const data = await response.json().catch(() => ({}));
        throw Error(data.error || "Запрос не выполнен (" + response.status + ")");
    }
    return method === "GET" ? response.json() : null;
}

function category(video) {
    return video.status === "READY" ? "ready" : video.status === "FAILED" ? "failed" : "pending";
}

function render() {
    const library = $("#library");
    const query = $("#search").value.toLowerCase();
    library.replaceChildren();
    $("#summary").textContent =
        videos.length +
        " видео · " +
        (videos.reduce((sum, video) => sum + video.bytes, 0) / 1048576).toFixed(1) +
        " МБ исходников";

    for (const video of videos) {
        const group = category(video);
        if ((filter !== "all" && group !== filter) || !video.title.toLowerCase().includes(query))
            continue;

        const card = element("button", "", "card");
        const thumb = element("div", group === "failed" ? "!" : "···", "thumb");
        if (group === "ready") {
            const image = new Image();
            image.alt = "";
            image.src = "/media/" + video.id + "/poster.jpg";
            thumb.replaceChildren(image);
        }
        const meta = element("div", "", "meta");
        const duration = video.duration
            ? Math.floor(video.duration / 60) +
              ":" +
              String(Math.floor(video.duration % 60)).padStart(2, "0") +
              " · "
            : "";
        meta.append(
            element("b", video.title),
            element(
                "small",
                duration +
                    (video.bytes / 1048576).toFixed(1) +
                    " МБ · " +
                    (video.qualities || video.error || "Попытка " + video.attempt),
            ),
        );
        const status =
            names[video.status] + (video.status === "PROCESSING" ? " " + video.progress + "%" : "");
        card.append(thumb, meta, element("span", status, "badge " + group));
        card.onclick = () => openVideo(video);
        library.append(card);
    }
    if (!library.children.length) {
        library.append(
            element(
                "div",
                videos.length ? "Ничего не найдено" : "Здесь появятся ваши видео и статус обработки",
                "empty",
            ),
        );
    }
}

async function refresh() {
    try {
        const data = await request(api);
        $("#connection").textContent = "На связи";
        $("#connection").className = "online";
        const snapshot = JSON.stringify(data);
        if (previous === snapshot) return;
        previous = snapshot;
        videos = data;
        render();
        if (dialog.open) {
            const current = videos.find((v) => v.id === selected.id);
            if (!current) dialog.close();
            else if (current.status !== selected.status) openVideo(current);
        }
    } catch {
        $("#connection").textContent = "Нет связи";
        $("#connection").className = "";
    }
}

function stop() {
    hls?.destroy();
    hls = null;
    player.pause();
    player.removeAttribute("src");
    player.load();
}

async function openVideo(video) {
    selected = video;
    stop();
    $("h2").textContent = video.title;
    $("#detail").textContent = video.error || video.qualities || names[video.status];
    $("#retry").hidden = video.status !== "FAILED";
    $("#remove").disabled = video.status === "PROCESSING";
    quality.hidden = player.hidden = video.status !== "READY";
    if (!player.hidden) {
        const url = "/media/" + video.id + "/master.m3u8";
        if (Hls.isSupported()) {
            hls = new Hls();
            quality.replaceChildren(new Option("Авто", "-1"));
            hls.on(Hls.Events.MANIFEST_PARSED, (_, data) => {
                data.levels.forEach((level, index) =>
                    quality.add(new Option(level.name || level.height + "p", index)),
                );
            });
            quality.onchange = () => {
                hls.currentLevel = Number(quality.value);
            };
            hls.on(Hls.Events.ERROR, (_, error) => {
                if (error.fatal) $("#detail").textContent = "Ошибка воспроизведения";
            });
            hls.loadSource(url);
            hls.attachMedia(player);
        } else {
            quality.hidden = true;
            player.src = url;
        }
    }
    if (!dialog.open) dialog.showModal();
    const history = $("#history");
    history.replaceChildren();
    try {
        const rows = await request(api + "/" + video.id + "/history");
        if (selected !== video) return;
        for (const row of rows.reverse()) {
            history.append(
                element(
                    "div",
                    new Date(row.recorded_at).toLocaleString("ru") +
                        " · №" +
                        row.attempt +
                        " · " +
                        names[row.status],
                ),
            );
        }
    } catch (error) {
        history.textContent = error.message;
    }
}

async function action(retry) {
    if (!retry && !confirm("Удалить исходник и все версии видео?")) return;
    try {
        await request(
            api + "/" + selected.id + (retry ? "/retry" : ""),
            retry ? "POST" : "DELETE",
            undefined,
            { "X-Attempt": String(selected.attempt) },
        );
        dialog.close();
        await refresh();
    } catch (error) {
        $("#detail").textContent = error.message;
    }
}

const drop = $("#drop");
async function upload(file) {
    if (!file || drop.disabled) return;
    const message = $("#message");
    if (!file.size || file.size > 512 * 1048576) {
        message.textContent = "Нужен непустой файл до 512 МБ";
        return;
    }
    drop.disabled = true;
    message.textContent = "Загрузка " + file.name + "…";
    try {
        await request(api, "POST", file, { "X-Title": encodeURIComponent(file.name.slice(0, 120)) });
        message.textContent = "";
        $("#search").value = "";
        $("[data-filter=all]").click();
        await refresh();
    } catch (error) {
        message.textContent = error.message;
    } finally {
        drop.disabled = false;
        $("#file").value = "";
    }
}

$("#close").onclick = () => dialog.close();
dialog.onclose = stop;
$("#remove").onclick = () => action(false);
$("#retry").onclick = () => action(true);
$("#search").oninput = render;
$("#filters").onclick = (event) => {
    if (!event.target.dataset.filter) return;
    $(".active").classList.remove("active");
    event.target.classList.add("active");
    filter = event.target.dataset.filter;
    render();
};
drop.onclick = () => $("#file").click();
$("#file").onchange = (event) => upload(event.target.files[0]);
drop.ondragover = (event) => {
    event.preventDefault();
    drop.classList.add("over");
};
drop.ondragleave = () => drop.classList.remove("over");
drop.ondrop = (event) => {
    event.preventDefault();
    drop.classList.remove("over");
    upload(event.dataTransfer.files[0]);
};
refresh();
setInterval(refresh, 2000);
