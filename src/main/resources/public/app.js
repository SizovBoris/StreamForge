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
let personal = false;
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
    if (response.status === 401) location.reload();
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
    const rows = videos.filter((v) => (personal ? v.mine : v.shared_at));
    $("#summary").textContent = rows.length + " видео";
    for (const video of rows) {
        const group = category(video);
        const author = video.author ? "@" + video.author : "Демо";
        if (
            (filter !== "all" && group !== filter) ||
            !(video.title + " " + author).toLowerCase().includes(query)
        )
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
                author +
                    " · " +
                    duration +
                    (video.bytes / 1048576).toFixed(1) +
                    " МБ · " +
                    (video.qualities || video.error || "Попытка " + video.attempt),
            ),
        );
        const status =
            (group === "ready" ? (video.shared_at ? "Опубликовано" : "Черновик") : names[video.status]) +
            (video.status === "PROCESSING" ? " " + video.progress + "%" : "");
        card.append(thumb, meta, element("span", status, "badge " + group));
        card.onclick = () => openVideo(video);
        library.append(card);
    }
    if (!library.children.length) {
        library.append(
            element(
                "div",
                rows.length
                    ? "Ничего не найдено"
                    : personal
                      ? "Загрузите первый ролик. До публикации он виден только вам."
                      : "Пока нет публикаций. Перейдите в «Мои видео», чтобы загрузить ролик.",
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
            else if (current.status !== selected.status || current.shared_at !== selected.shared_at)
                openVideo(current);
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
    $("#remove").hidden = $("h3").hidden = $("#history").hidden = !video.mine;
    $("#sharing").hidden = !video.mine || video.status !== "READY";
    $("#title").value = video.title;
    $("#title").hidden = Boolean(video.shared_at);
    $("#publish").textContent = video.shared_at ? "Снять с публикации" : "Опубликовать";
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
    if (!video.mine) return;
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
$("#publish").onclick = async () => {
    try {
        const path = api + "/" + selected.id + (selected.shared_at ? "/hide" : "/publish");
        await request(path, "POST", undefined, {
            "X-Title": encodeURIComponent($("#title").value.trim()),
        });
        dialog.close();
        await refresh();
    } catch (error) {
        $("#detail").textContent = error.message;
    }
};

function section(mine) {
    personal = mine;
    $("#heading").textContent = mine ? "Мои видео" : "Новые публикации";
    $("#feed").classList.toggle("chosen", !mine);
    $("#mine").classList.toggle("chosen", mine);
    $("#filters").hidden = drop.hidden = !mine;
    $("#search").value = "";
    $("[data-filter=all]").click();
}

$("#feed").onclick = () => section(false);
$("#mine").onclick = () => section(true);

let verification = location.hash.match(/^#verify=([A-Za-z0-9_-]{43})$/)?.[1];
let signup = false;
let localMail = false;
function mode(register) {
    signup = register;
    $("#mailField").hidden = !register;
    $("#email").disabled = !register;
    $("#email").required = register;
    $("#resend").hidden = $("#inbox").hidden = true;
    $("#register").classList.toggle("chosen", register);
    $("#login").classList.toggle("chosen", !register);
    $("#welcome").textContent = register ? "Создать аккаунт" : "Вход в StreamForge";
    $("#submit").textContent = register ? "Зарегистрироваться" : "Войти";
    $("#password").autocomplete = register ? "new-password" : "current-password";
    $("#repeat").hidden = !register;
    $("#confirm").required = register;
    $("#confirm").disabled = !register;
    $("#problem").textContent = "";
}

$("#register").onclick = () => mode(true);
$("#login").onclick = () => mode(false);
$("#logout").onclick = async () => {
    try {
        await request("/api/logout", "POST");
        location.reload();
    } catch {
        $("#connection").textContent = "Не удалось выйти";
    }
};

function notice(message, success = false) {
    $("#problem").classList.toggle("success", success);
    $("#problem").textContent = message;
}

async function submitAccount(action) {
    const password = $("#password").value;
    const username = $("#name").value;
    if (action === "register" && password !== $("#confirm").value) {
        notice("Пароли не совпадают");
        return;
    }
    const data = action === "verify" ? { token: verification, password } : { username, password };
    if (action === "register") data.email = $("#email").value;
    $("#submit").disabled = $("#resend").disabled = true;
    try {
        const response = await fetch("/api/" + action, {
            method: "POST",
            headers: { "Content-Type": "application/json", "X-StreamForge": "1" },
            body: JSON.stringify(data),
        });
        if (response.ok) {
            if (action === "login") {
                location.reload();
            } else if (action === "verify") {
                location.replace("/?confirmed");
            } else {
                mode(false);
                $("#resend").hidden = false;
                $("#inbox").hidden = !localMail;
                notice(
                    localMail
                        ? "Откройте Mailpit и перейдите по ссылке из письма. Ссылка действует 30 минут."
                        : "Проверьте почту. Ссылка действует 30 минут.",
                    true,
                );
            }
            return;
        }
        if (response.status === 403) {
            $("#resend").hidden = false;
            $("#inbox").hidden = !localMail;
        }
        notice(
            {
                400: "Проверьте введённые данные",
                401: "Неверное имя или пароль",
                403: "Подтвердите почту перед входом",
                409: "Имя или адрес уже заняты",
                410: "Ссылка уже использована или устарела. Запросите новую на странице входа.",
                429: "Повторите через минуту.",
            }[response.status] || "Сервис недоступен",
        );
    } catch {
        notice("Нет связи с сервером");
    } finally {
        $("#submit").disabled = $("#resend").disabled = false;
    }
}

$("#auth").onsubmit = (event) => {
    event.preventDefault();
    submitAccount(verification ? "verify" : signup ? "register" : "login");
};
$("#resend").onclick = () => submitAccount("resend");

window.addEventListener("hashchange", () => {
    if (location.hash.startsWith("#verify=")) location.reload();
});

async function initialize() {
    mode(false);
    if (verification) {
        $("#loginName").hidden = $("#name").disabled = $("#auth small").hidden = true;
        $("#auth .switch").hidden = true;
        $("#welcome").textContent = "Подтвердите почту";
        $("#hint").textContent = "Введите пароль, заданный при регистрации";
        $("#submit").textContent = "Подтвердить почту";
        const back = element("a", "Вернуться ко входу");
        back.href = "/";
        $("#auth").append(back);
        return;
    }
    if (location.search === "?confirmed") {
        notice("Почта подтверждена. Войдите в аккаунт.", true);
        history.replaceState(null, "", "/");
    }
    localMail = (await (await fetch("/api/config")).json()).localMail;
    const response = await fetch("/api/me");
    if (!response.ok) return;
    const user = await response.json();
    $("#username").textContent = "@" + user.username;
    $("#gate").hidden = true;
    $("main").hidden = $("#account").hidden = false;
    section(false);
    await refresh();
    setInterval(refresh, 2000);
}
initialize().catch(() => {
    $("#problem").textContent = "Нет связи с сервером";
});
