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
    const rows = feedRows();
    drawChannels(query);
    if (page === "channels") return;
    $("#summary").textContent = rows.length + " видео";
    for (const video of rows) {
        const group = category(video);
        const author = video.author || "Демо";
        if (
            (filter !== "all" && group !== filter) ||
            !(
                video.title +
                " " +
                video.description +
                " " +
                author +
                " @" +
                channels.get(video.channel)?.handle
            )
                .toLowerCase()
                .includes(query)
        )
            continue;

        const card = element("button", "", "card");
        const thumb = element("div", group === "failed" ? "!" : "···", "thumb");
        if (group === "ready") {
            const image = new Image();
            image.alt = "";
            image.src = coverUrl(video);
            image.loading = "lazy";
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
            (group === "ready"
                ? video.restricted
                    ? "Скрыто модератором"
                    : video.shared_at
                      ? "Опубликовано"
                      : "Черновик"
                : names[video.status]) +
            (video.status === "PROCESSING" ? " " + video.progress + "%" : "");
        card.append(thumb, meta);
        if (personal) {
            card.append(element("span", status, "badge " + group));
        } else {
            const creator = channels.get(video.channel);
            thumb.append(element("time", duration.split(" · ")[0]));
            meta.replaceChildren(
                element("b", video.title),
                element("small", author),
                element(
                    "small",
                    video.views +
                        " просм. · ♥ " +
                        video.likes +
                        " · " +
                        new Date(video.shared_at).toLocaleDateString("ru"),
                ),
            );
            if (creator) meta.prepend(avatar(creator));
            if (video.via) meta.append(element("small", "↻ Репост · " + video.via, "via"));
        }
        card.onclick = () => watch(video);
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
                      : emptyMessage(),
                "empty",
            ),
        );
    }
}

let revision = 0;
async function refresh() {
    const version = ++revision;
    try {
        const [data, directory] = await Promise.all([request(api), request("/api/channels")]);
        if (version !== revision) return;
        $("#connection").textContent = "На связи";
        $("#connection").className = "online";
        const snapshot = JSON.stringify([data, directory]);
        if (previous === snapshot) return;
        previous = snapshot;
        const changedChannels =
            JSON.stringify([...channels.values()]) !== JSON.stringify(directory.channels);
        videos = data;
        channels = new Map(directory.channels.map((c) => [c.id, c]));
        reposts = directory.reposts;
        const mine = channels.get(me.id);
        if (mine) {
            $("#username").replaceChildren(avatar(mine));
            $("#username").title = mine.name + " · Мой канал";
        }
        render();
        if (dialog.open) {
            const current = videos.find((v) => v.id === selected.id);
            if (!current) dialog.close();
            else if (
                current.restricted !== selected.restricted ||
                current.status !== selected.status ||
                current.shared_at !== selected.shared_at
            )
                openVideo(current);
            else {
                if (isPublic(current) && (changedChannels || selected.replies !== current.replies))
                    loadComments(current.id);
                selected = current;
                displayDetails(current);
                if (isPublic(current)) updateReactions();
            }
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
    $("dialog h2").textContent = video.title;
    $("#detail").textContent = video.error || video.qualities || names[video.status];
    $("#retry").hidden = video.status !== "FAILED";
    $("#remove").hidden = $("#historyTitle").hidden = $("#history").hidden = !video.mine;
    $("#sharing").hidden = !video.mine || video.restricted || video.status !== "READY";
    displayDetails(video);
    resetDetails(video);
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
    setupDiscussion(video);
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
dialog.onclose = () => {
    stop();
    if (location.hash.startsWith("#watch/")) history.replaceState(null, "", returnHash);
};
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
        if (!$("#videoEditor").hidden && !(await saveDetails())) return;
        const path = api + "/" + selected.id + (selected.shared_at ? "/hide" : "/publish");
        await request(path, "POST", undefined, {
            "X-Title": encodeURIComponent(selected.title),
        });
        dialog.close();
        await refresh();
    } catch (error) {
        $("#detail").textContent = error.message;
    }
};

let signup = false;
let me;
const roles = { USER: "Пользователь", MODERATOR: "Модератор", ADMIN: "Администратор" };

function mode(register) {
    signup = register;
    $("#loginName").hidden = $("#repeat").hidden = !register;
    $("#name").required = $("#confirm").required = register;
    $("#name").disabled = $("#confirm").disabled = !register;
    $("#register").classList.toggle("chosen", register);
    $("#login").classList.toggle("chosen", !register);
    $("#welcome").textContent = register ? "Создать аккаунт" : "Вход в StreamForge";
    $("#submit").textContent = register ? "Зарегистрироваться" : "Войти";
    $("#password").autocomplete = register ? "new-password" : "current-password";
    $("#problem").textContent = "";
}

$("#register").onclick = () => mode(true);
$("#login").onclick = () => mode(false);
$("#show").onchange = () => {
    $("#password").type = $("#confirm").type = $("#show").checked ? "text" : "password";
};
$("#logout").onclick = async () => {
    try {
        await request("/api/logout", "POST");
        location.replace("/");
    } catch {
        $("#connection").textContent = "Не удалось выйти";
    }
};
$("#auth").onsubmit = async (event) => {
    event.preventDefault();
    const data = { email: $("#email").value.trim(), password: $("#password").value };
    const problem = $("#problem");
    if (signup) {
        data.username = $("#name").value.trim();
        if (data.password !== $("#confirm").value) {
            problem.textContent = "Пароли не совпадают";
            return;
        }
    }
    $("#submit").disabled = true;
    try {
        const response = await fetch(signup ? "/api/register" : "/api/login", {
            method: "POST",
            headers: { "Content-Type": "application/json", "X-StreamForge": "1" },
            body: JSON.stringify(data),
        });
        if (response.ok) {
            location.reload();
            return;
        }
        problem.textContent =
            {
                400: "Проверьте имя, почту и длину пароля",
                401: "Неверная почта или пароль",
                403: "Аккаунт заблокирован",
                409: "Эта почта уже зарегистрирована",
                429: "Повторите через минуту",
            }[response.status] || "Сервис недоступен";
    } catch {
        problem.textContent = "Нет связи с сервером";
    } finally {
        $("#submit").disabled = false;
    }
};

function panelRow(parent, name, detail) {
    const row = element("div", "", "panelRow");
    const text = element("div", "");
    text.append(element("b", name), element("small", detail));
    row.append(text);
    $(parent).append(row);
    return row;
}

async function change(path, label) {
    if (!confirm(label + "?")) return;
    try {
        await request(path, "POST");
        await panel();
    } catch {
        $("#panelStatus").textContent = "Изменение не выполнено. Проверьте права и обновите страницу.";
    }
}

function control(row, label, path) {
    const button = element("button", label);
    button.onclick = () => change(path, label);
    row.append(button);
}

async function panel() {
    const admin = me.role === "ADMIN";
    $("#panelTitle").textContent = admin ? "Администрирование" : "Модерация";
    $("#topSearch").hidden = true;
    $("#panel").hidden = false;
    $("main").hidden = true;
    $("#audit").hidden = !admin;
    for (const selector of ["#members", "#posts", "#events"]) $(selector).replaceChildren();
    const users = await request("/api/mod/users");
    const videos = await request("/api/mod/videos");
    $("#panelStatus").textContent = users.length + " аккаунтов · " + videos.length + " публикаций";
    for (const user of users) {
        const row = panelRow(
            "#members",
            user.name,
            roles[user.role] +
                " · ID " +
                user.id.slice(0, 8) +
                " · видео " +
                user.total +
                (user.blocked ? " · Заблокирован" : ""),
        );
        if (user.id === me.id) continue;
        if (admin && !user.blocked) {
            const select = element("select", "");
            select.ariaLabel = "Роль " + user.name;
            for (const [value, name] of Object.entries(roles)) select.add(new Option(name, value));
            select.value = user.role;
            select.onchange = () => {
                const next = select.value;
                select.value = user.role;
                change(
                    "/api/admin/users/" + user.id + "/role/" + next,
                    "Назначить «" + roles[next] + "» для " + user.name,
                );
            };
            row.append(select);
        }
        if (user.role === "USER" || (admin && user.role === "MODERATOR")) {
            control(
                row,
                user.blocked ? "Разблокировать" : "Заблокировать",
                "/api/mod/users/" + user.id + "/block/" + !user.blocked,
            );
        }
    }
    for (const video of videos) {
        const row = panelRow(
            "#posts",
            video.title,
            video.name + " · ID " + video.owner.slice(0, 8) + (video.restricted ? " · Скрыто" : ""),
        );
        if (video.owner !== me.id && (video.role === "USER" || (admin && video.role === "MODERATOR"))) {
            control(
                row,
                video.restricted ? "Восстановить" : "Скрыть",
                "/api/mod/videos/" + video.id + "/restrict/" + !video.restricted,
            );
        }
    }
    if (!videos.length) $("#posts").textContent = "Публикаций пока нет";
    if (admin) {
        const actions = {
            ...roles,
            BLOCK: "Блокировка",
            UNBLOCK: "Разблокировка",
            RESTRICT: "Скрытие",
            RESTORE: "Восстановление",
        };
        for (const event of await request("/api/admin/log")) {
            panelRow(
                "#events",
                actions[event.action] + " · " + event.target.slice(0, 8),
                event.name + " · " + new Date(event.recorded_at).toLocaleString("ru"),
            );
        }
        if (!$("#events").children.length) $("#events").textContent = "Действий пока нет";
    }
}

$("#manage").onclick = () => panel().catch(() => location.reload());
$("#return").onclick = () => {
    $("#topSearch").hidden = false;
    $("#panel").hidden = true;
    $("main").hidden = false;
    refresh();
};

async function initialize() {
    mode(false);
    const response = await fetch("/api/me");
    if (!response.ok) return;
    me = await response.json();
    $("#topSearch").hidden = false;
    document.body.classList.add("signed");
    $("#manage").hidden = me.role === "USER";
    $("#gate").hidden = true;
    $("main").hidden = $("#account").hidden = false;
    await refresh();
    route();
    setInterval(refresh, 2000);
}
