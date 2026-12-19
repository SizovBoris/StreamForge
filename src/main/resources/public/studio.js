const pickers = {};

function picture(url) {
    const img = new Image();
    img.alt = "";
    img.src = url;
    return img;
}

function channelUrlFor(channel, kind) {
    return "/api/channels/" + channel.id + "/" + kind + "?v=" + channel.art_version;
}

function avatar(channel) {
    const badge = element("span", Array.from(channel.name)[0].toUpperCase(), "avatar");
    if (channel.has_avatar) badge.replaceChildren(picture(channelUrlFor(channel, "avatar")));
    return badge;
}

function coverUrl(video) {
    return video.has_thumbnail
        ? api + "/" + video.id + "/thumbnail?v=" + video.cover_version
        : "/media/" + video.id + "/poster.jpg";
}

class ImagePicker {
    constructor(kind, label, width, height, current, fallback) {
        this.kind = kind;
        this.root = $("#" + kind + "Picker");
        this.fallback = fallback;
        this.current = current;
        this.result = undefined;
        this.preview = element("div", "", "preview " + kind);
        this.canvas = element("canvas", "");
        this.canvas.width = width;
        this.canvas.height = height;
        this.zoom = element("input", "");
        this.zoom.type = "range";
        this.zoom.min = 1;
        this.zoom.max = 3;
        this.zoom.step = 0.01;
        this.zoom.ariaLabel = "Масштаб · " + label;
        this.zoom.oninput = () => this.draw();
        this.error = element("small", "", "pickError");
        this.info = element("small", "");
        this.input = element("input", "");
        this.input.type = "file";
        this.input.hidden = true;
        this.input.accept = "image/png,image/jpeg,image/webp";
        this.input.onchange = () => this.load(this.input.files[0]);
        const choose = element("button", "Выбрать файл");
        this.clear = element("button", "Сбросить");
        choose.type = this.clear.type = "button";
        choose.onclick = () => this.input.click();
        this.clear.onclick = () => this.reset(true);
        const tools = element("div", "", "pickerTools");
        tools.append(choose, this.clear);
        this.root.replaceChildren(
            element("b", label),
            this.preview,
            this.input,
            this.zoom,
            tools,
            this.info,
            this.error,
        );
        this.canvas.onpointerdown = (event) => {
            this.canvas.setPointerCapture(event.pointerId);
            this.drag = [event.clientX, event.clientY, this.x, this.y];
        };
        this.canvas.onpointermove = (event) => {
            if (!this.drag || !this.canvas.hasPointerCapture(event.pointerId)) return;
            const [x, y, startX, startY] = this.drag;
            const ratio = width / this.canvas.getBoundingClientRect().width;
            this.x = startX + (event.clientX - x) * ratio;
            this.y = startY + (event.clientY - y) * ratio;
            this.draw();
        };
        this.reset(false);
    }

    reset(clear) {
        this.sequence = (this.sequence || 0) + 1;
        this.pending = false;
        this.image?.close();
        this.image = null;
        this.error.textContent = "";
        this.input.value = "";
        this.result = clear ? "" : undefined;
        this.clear.hidden = clear || !this.current;
        this.zoom.hidden = true;
        const url = clear ? this.fallback : this.current || this.fallback;
        this.preview.replaceChildren(url ? picture(url) : element("span", "＋"));
        this.info.textContent =
            this.canvas.width + " × " + this.canvas.height + " · JPG, PNG, WebP до 10 МБ";
    }

    async load(file) {
        if (!file) return;
        const seq = ++this.sequence;
        this.error.textContent = "";
        this.pending = true;
        try {
            if (
                !["image/jpeg", "image/png", "image/webp"].includes(file.type) ||
                file.size > 10 * 1024 * 1024
            )
                throw Error();
            const bitmap = await createImageBitmap(file);
            if (seq !== this.sequence || bitmap.width * bitmap.height > 32000000) {
                bitmap.close();
                if (seq !== this.sequence) return;
                throw Error();
            }
            this.image?.close();
            this.image = bitmap;
            this.x = this.y = 0;
            this.zoom.value = 1;
            this.zoom.hidden = this.clear.hidden = false;
            this.preview.replaceChildren(this.canvas);
            this.info.textContent = "Перетащите фото и настройте масштаб";
            this.draw();
        } catch {
            if (seq === this.sequence) {
                this.error.textContent = "Нужна картинка до 10 МБ и 32 Мп";
                this.clear.hidden = false;
            }
        } finally {
            if (seq === this.sequence) {
                this.pending = false;
                this.input.value = "";
            }
        }
    }

    draw() {
        const { width: w, height: h } = this.canvas;
        const scale = Math.max(w / this.image.width, h / this.image.height) * this.zoom.value;
        const dw = this.image.width * scale,
            dh = this.image.height * scale;
        const clamp = (v, limit) => Math.max(-limit, Math.min(v, limit));
        this.x = clamp(this.x, (dw - w) / 2);
        this.y = clamp(this.y, (dh - h) / 2);
        const ctx = this.canvas.getContext("2d");
        ctx.fillStyle = "#191a20";
        ctx.fillRect(0, 0, w, h);
        ctx.imageSmoothingQuality = "high";
        ctx.drawImage(this.image, (w - dw) / 2 + this.x, (h - dh) / 2 + this.y, dw, dh);
    }

    value() {
        if (this.pending || this.error.textContent) throw Error();
        return this.image ? this.canvas.toDataURL("image/jpeg", 0.9).split(",")[1] : this.result;
    }
}

function channelArt(channel) {
    pickers.avatar?.reset(false);
    pickers.banner?.reset(false);
    pickers.avatar = new ImagePicker(
        "avatar",
        "Аватар",
        400,
        400,
        channel.has_avatar && channelUrlFor(channel, "avatar"),
    );
    pickers.banner = new ImagePicker(
        "banner",
        "Баннер",
        1600,
        400,
        channel.has_banner && channelUrlFor(channel, "banner"),
        "/waves.svg",
    );
}

function displayDetails(video) {
    $("dialog h2").textContent = video.title;
    $("#description").textContent = video.description;
    $("#description").hidden = !video.description;
    if (video.status === "READY") player.poster = coverUrl(video);
    else player.removeAttribute("poster");
}

function resetDetails(video) {
    $("#videoEditor").hidden = true;
    $("#editDetails").hidden = false;
    $("#videoError").textContent = "";
    $("#title").value = video.title;
    $("#videoText").value = video.description;
    pickers.thumbnail?.reset(false);
    if (!video.shared_at && video.mine && !video.restricted && video.status === "READY") editDetails();
}

function editDetails() {
    $("#videoEditor").hidden = false;
    $("#editDetails").hidden = true;
    $("#videoError").textContent = "";
    $("#title").value = selected.title;
    $("#videoText").value = selected.description;
    pickers.thumbnail = new ImagePicker(
        "thumbnail",
        "Превью видео",
        1280,
        720,
        selected.has_thumbnail && coverUrl(selected),
        "/media/" + selected.id + "/poster.jpg",
    );
}

async function saveDetails() {
    const id = selected.id;
    if (!$("#videoEditor").reportValidity()) return false;
    try {
        const title = $("#title").value.trim();
        await sendJson(api + "/" + id + "/details", "PUT", {
            title,
            description: $("#videoText").value,
            thumbnail: pickers.thumbnail.value(),
        });
        if (selected.id !== id || !dialog.open) return false;
        selected = { ...selected, title };
        $("#videoEditor").hidden = true;
        $("#editDetails").hidden = false;
        pickers.thumbnail.reset(false);
        await refresh();
        return selected.id === id && dialog.open;
    } catch {
        $("#videoError").textContent = "Не удалось сохранить. Проверьте название и изображение.";
        return false;
    }
}

$("#editDetails").onclick = editDetails;
$("#cancelDetails").onclick = () => {
    pickers.thumbnail?.reset(false);
    $("#videoEditor").hidden = true;
    $("#editDetails").hidden = false;
};
$("#videoEditor").onsubmit = (event) => {
    event.preventDefault();
    saveDetails();
};

function goToSection(hash) {
    if (!$("#panel").hidden) $("#return").click();
    location.hash = hash;
}
$("#username").onclick = () => goToSection(channelUrl(me.id));
$("#newVideo").onclick = () => {
    goToSection("mine");
    $("#file").click();
};

const icons = {
    feed: "M3 10 12 3 21 10V21H15V14H9V21H3Z",
    following: "M3 8H21V21H3ZM6 5H18M9 2H15M10 12L15 14.5L10 17Z",
    channels: "M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z",
    liked: "M12 21 4 13C-2 6 6 0 12 6C18 0 26 6 20 13Z",
    later: "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M12 7V12L16 14",
    own: "M16 8A4 4 0 1 1 8 8A4 4 0 1 1 16 8M4 21C4 12 20 12 20 21Z",
    mine: "M2 5H22V19H2ZM10 9L15 12L10 15Z",
};
for (const [id, path] of Object.entries(icons)) {
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("aria-hidden", "true");
    const shape = document.createElementNS(svg.namespaceURI, "path");
    shape.setAttribute("d", path);
    svg.append(shape);
    $("#" + id).prepend(svg);
}
