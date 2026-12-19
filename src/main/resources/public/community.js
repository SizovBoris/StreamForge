let channels = new Map(),
    reposts = [];
let page = "feed",
    channelId,
    returnHash = "#feed",
    replying = null;
const titles = {
    feed: "Новые публикации",
    channels: "Каналы",
    following: "Подписки",
    mine: "Мои видео",
    liked: "Понравилось",
    later: "Смотреть позже",
    channel: "Публикации",
};
const isPublic = (video) => video && video.shared_at && video.status === "READY" && !video.restricted;
const channelUrl = (id) => "#channel/" + id;

function feedRows() {
    if (personal) return videos.filter((v) => v.mine);
    const published = videos.filter(isPublic);
    if (page === "liked") return published.filter((v) => v.liked);
    if (page === "later") return published.filter((v) => v.saved);
    if (page !== "following" && page !== "channel") return published;

    const include = (id) => (page === "following" ? channels.get(id)?.following : id === channelId);
    const items = published.filter((v) => include(v.channel));
    const byId = new Map(published.map((v) => [v.id, v]));
    for (const post of reposts) {
        const original = byId.get(post.video_id);
        if (original && include(post.channel)) {
            items.push({ ...original, via: channels.get(post.channel)?.name, date: post.created_at });
        }
    }
    const seen = new Set();
    return items
        .sort((a, b) => new Date(b.date || b.shared_at) - new Date(a.date || a.shared_at))
        .filter((item) => !seen.has(item.id) && seen.add(item.id));
}

function emptyMessage() {
    return (
        {
            following: "Здесь появятся видео и репосты каналов, на которые вы подпишетесь.",
            channel: "На канале пока нет публикаций.",
            liked: "Нажмите «Нравится» под видео, чтобы добавить его сюда.",
            later: "Добавляйте видео в «Смотреть позже» кнопкой под плеером.",
        }[page] || "Пока нет публикаций. Перейдите в «Мои видео», чтобы загрузить ролик."
    );
}

function watch(video) {
    returnHash = location.hash || "#feed";
    if (isPublic(video)) history.replaceState(null, "", "#watch/" + video.id);
    openVideo(video);
}

function route() {
    if (!me) return;
    if (dialog.open) dialog.close();
    const [target, id] = location.hash.slice(1).split("/");
    page = Object.hasOwn(titles, target) ? target : "feed";
    channelId = id;
    personal = page === "mine";
    $("#editor").hidden = true;
    $("#message").textContent = "";
    $("#heading").textContent = titles[page];
    $("#library").classList.toggle("tiles", !personal);
    $("#library").hidden = page === "channels";
    for (const tab of $("#tabs").children) {
        tab.classList.toggle(
            "chosen",
            tab.id === page || (tab.id === "own" && page === "channel" && channelId === me.id),
        );
    }
    $("#filters").hidden = drop.hidden = !personal;
    $("#search").placeholder = page === "channels" ? "Название или @имя" : "Название или автор";
    $("#search").value = "";
    $("[data-filter=all]").click();
    if (target === "watch") {
        const video = videos.find((v) => v.id === id);
        if (isPublic(video)) {
            returnHash = "#feed";
            openVideo(video);
        } else $("#message").textContent = "Видео недоступно или снято с публикации.";
    }
}

for (const tab of $("#tabs").children) {
    tab.onclick = () => {
        location.hash = tab.id === "own" ? channelUrl(me.id) : tab.id;
    };
}
window.addEventListener("hashchange", route);

function authorLink(channel) {
    const link = element("a", "", "creator");
    link.href = channelUrl(channel.id);
    const initials = avatar(channel);
    const text = element("div", "");
    text.append(
        element("b", channel.name),
        element(
            "small",
            (channel.handle.startsWith("sf_") ? "" : "@" + channel.handle + " · ") +
                "подписчиков " +
                channel.followers,
        ),
    );
    link.append(initials, text);
    link.onclick = () => {
        if (dialog.open) dialog.close();
        location.hash = link.hash;
        return false;
    };
    return link;
}

function subscription(channel) {
    const button = element(
        "button",
        channel.following ? "Вы подписаны" : "Подписаться",
        channel.following ? "" : "primary",
    );
    button.hidden = channel.id === me.id;
    button.onclick = async () => {
        button.disabled = true;
        try {
            await request(
                "/api/channels/" + channel.id + "/subscription",
                channel.following ? "DELETE" : "PUT",
            );
            await refresh();
        } catch {
            button.textContent = "Ошибка подписки";
        } finally {
            button.disabled = false;
        }
    };
    return button;
}

function drawChannels(query) {
    const directory = $("#directory"),
        profile = $("#profile");
    profile.hidden = page !== "channel";
    directory.hidden = !["channels", "following"].includes(page);
    directory.replaceChildren();
    profile.replaceChildren();
    if (page === "channel") {
        const channel = channels.get(channelId);
        if (!channel) {
            profile.textContent = "Канал недоступен";
            return;
        }
        const row = element("div", "", "line");
        row.append(authorLink(channel));
        if (channel.id === me.id) {
            const edit = element("button", "Настроить канал");
            edit.onclick = () => {
                $("#editor").hidden = false;
                $("#editorError").textContent = "";
                $("#channelName").value = channel.name;
                $("#handle").value = channel.handle.startsWith("sf_") ? "" : channel.handle;
                $("#handle").placeholder = "Например, night_cinema";
                $("#handle").required = !channel.handle.startsWith("sf_");
                $("#bio").value = channel.bio;
                channelArt(channel);
                $("#editor").scrollIntoView({ behavior: "smooth", block: "start" });
            };
            row.append(edit);
        } else row.append(subscription(channel));
        const cover = element("div", "", "banner");
        if (channel.has_banner) cover.append(picture(channelUrlFor(channel, "banner")));
        profile.append(cover, row, element("p", channel.bio));
    }
    if (directory.hidden) return;
    for (const channel of channels.values()) {
        if (page === "following" && !channel.following) continue;
        if (page === "channels" && !(channel.name + " @" + channel.handle).toLowerCase().includes(query))
            continue;
        const row = element("div", "", "channelRow");
        row.append(
            authorLink(channel),
            element("small", channel.uploads + " видео"),
            subscription(channel),
        );
        directory.append(row);
    }
    if (page === "channels") {
        $("#summary").textContent = "Найдено " + directory.children.length;
        if (!directory.children.length) directory.append(element("div", "Каналы не найдены", "empty"));
    }
}

const sendJson = (url, method, data) =>
    request(url, method, JSON.stringify(data), { "Content-Type": "application/json" });
$("#cancelEdit").onclick = () => {
    $("#editor").hidden = true;
};
$("#editor").onsubmit = async (event) => {
    event.preventDefault();
    try {
        await sendJson("/api/channels/me", "PUT", {
            name: $("#channelName").value,
            handle: $("#handle").value || channels.get(me.id).handle,
            bio: $("#bio").value,
            avatar: pickers.avatar.value(),
            banner: pickers.banner.value(),
        });
        $("#editor").hidden = true;
        await refresh();
    } catch {
        $("#editorError").textContent = "Проверьте изображения и @имя. Префикс sf_ зарезервирован.";
    }
};

function updateReactions() {
    const channel = channels.get(selected.channel);
    if (!channel) return;
    $("#byline").replaceChildren(authorLink(channel), subscription(channel));
    $("#like").textContent = "♥ Нравится · " + selected.likes;
    $("#repost").hidden = selected.mine;
    $("#repost").textContent = selected.reposted ? "Отменить репост" : "↻ Репост";
    $("#save").textContent = selected.saved ? "✓ Сохранено" : "Смотреть позже";
    for (const [id, active] of [
        ["like", selected.liked],
        ["repost", selected.reposted],
        ["save", selected.saved],
    ]) {
        $("#" + id).setAttribute("aria-pressed", String(Boolean(active)));
    }
    $("#commentCount").textContent = "Комментарии · " + selected.replies;
}

async function react(action, active) {
    const id = selected.id;
    try {
        await request(api + "/" + id + "/actions/" + action, active ? "DELETE" : "PUT");
        await refresh();
        if (action === "REPOST" && selected.id === id)
            $("#feedback").textContent = active ? "Репост отменён" : "Видео добавлено на ваш канал";
    } catch {
        $("#feedback").textContent = "Видео недоступно. Обновите страницу.";
    }
}
$("#like").onclick = () => react("LIKE", selected.liked);
$("#repost").onclick = () => react("REPOST", selected.reposted);
$("#save").onclick = () => react("SAVE", selected.saved);
$("#share").onclick = async () => {
    const link = location.origin + "/#watch/" + selected.id;
    try {
        await navigator.clipboard.writeText(link);
        $("#feedback").textContent = "Ссылка скопирована";
    } catch {
        $("#feedback").textContent = link;
    }
};

function setupDiscussion(video) {
    $("#social").hidden = !isPublic(video);
    $("#comments").replaceChildren();
    $("#body").value = $("#feedback").textContent = "";
    $("#replyTo").click();
    player.onplaying = null;
    if (!isPublic(video)) return;
    updateReactions();
    loadComments(video.id);
    player.onplaying = () => {
        player.onplaying = null;
        react("VIEW", false);
    };
}

function commentNode(comment) {
    const row = element("article", "", comment.parent ? "reply" : "");
    if (comment.body === null) {
        row.append(element("small", "Комментарий недоступен"));
        return row;
    }
    const channel = channels.get(comment.writer);
    const author = element("a", channel ? channel.name : "Автор");
    if (channel) row.append(avatar(channel));
    author.href = channelUrl(comment.writer);
    author.onclick = () => {
        dialog.close();
        location.hash = author.hash;
        return false;
    };
    row.append(
        author,
        ...(channel && !channel.handle.startsWith("sf_")
            ? [element("small", " @" + channel.handle)]
            : []),
        element("small", " · " + new Date(comment.created_at).toLocaleString("ru")),
        element("p", comment.body),
    );
    if (!comment.parent) {
        const reply = element("button", "Ответить");
        reply.onclick = () => {
            replying = comment.id;
            $("#replyTo").hidden = false;
            $("#replyTo").textContent = "Ответ " + author.textContent + " ×";
            $("#body").focus();
        };
        row.append(reply);
    }
    if (comment.removable) {
        const remove = element("button", "Удалить");
        const videoId = selected.id;
        remove.onclick = async () => {
            if (!confirm("Удалить комментарий?")) return;
            try {
                await request(api + "/" + videoId + "/comments/" + comment.id, "DELETE");
                await refresh();
                await loadComments(videoId);
            } catch {
                $("#feedback").textContent = "Не удалось удалить комментарий";
            }
        };
        row.append(remove);
    }
    return row;
}

let commentRevision = 0;
async function loadComments(id) {
    const revision = ++commentRevision;
    try {
        const comments = await request(api + "/" + id + "/comments");
        if (selected.id !== id || revision !== commentRevision || !isPublic(selected)) return;
        const threads = new Map();
        for (const item of comments) {
            if (!threads.has(item.parent)) threads.set(item.parent, []);
            threads.get(item.parent).push(item);
        }
        const list = $("#comments");
        list.replaceChildren();
        for (const root of (threads.get(null) || []).reverse()) {
            list.append(commentNode(root));
            for (const reply of threads.get(root.id) || []) list.append(commentNode(reply));
        }
    } catch {
        if (selected.id === id) $("#feedback").textContent = "Не удалось загрузить комментарии";
    }
}

$("#replyTo").onclick = () => {
    replying = null;
    $("#replyTo").hidden = true;
};
$("#discussion").onsubmit = async (event) => {
    event.preventDefault();
    const field = $("#body"),
        id = selected.id;
    if (!field.value.trim()) return;
    const button = $("#discussion .primary");
    button.disabled = true;
    try {
        await sendJson(api + "/" + id + "/comments", "POST", { body: field.value, parent: replying });
        if (selected.id !== id) return;
        field.value = "";
        $("#replyTo").click();
        await refresh();
        await loadComments(id);
    } catch {
        $("#feedback").textContent =
            "Не удалось отправить комментарий. Проверьте доступность видео и ответа.";
    } finally {
        button.disabled = false;
    }
};

initialize().catch(() => {
    $("#problem").textContent = "Нет связи с сервером";
});
