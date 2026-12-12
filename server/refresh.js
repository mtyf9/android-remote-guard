let revision = document.querySelector('meta[name="revision"]').content;
let active;
let sendingMode = false;
let nextClick = 0;
let pendingSince = 0;
let modeTimer;

// The live update replaces the form, so keep the click guard outside the DOM.
function syncModeButton() {
    const form = document.getElementById("mode");
    if (!form) return;
    clearTimeout(modeTimer);
    const now = Date.now();
    const pending = form.dataset.pending === "1";
    pendingSince = pending ? (pendingSince || now) : 0;
    // Allow an explicit reversal if the device stays unreachable.
    const delay = Math.max(nextClick, pendingSince + 5000) - now;
    const button = form.querySelector("button");
    button.disabled = sendingMode || delay > 0;
    if (button.disabled) {
        button.textContent = pending ? "等待确认…" : (sendingMode ? "提交中…" : "请稍候…");
        if (delay > 0) modeTimer = setTimeout(syncModeButton, delay);
    } else {
        button.textContent = (pending ? "改为" : "") + (form.elements.armed.value === "1" ? "开始布防" : "暂停布防");
    }
}

document.addEventListener("submit", async event => {
    const form = event.target;
    if (form.id !== "mode") return;
    event.preventDefault();
    if (sendingMode || form.querySelector("button").disabled) return;
    sendingMode = true;
    nextClick = Date.now() + 900;
    syncModeButton();
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 10000);
    try {
        const response = await fetch(form.action, {
            method: "POST", body: new URLSearchParams(new FormData(form)),
            headers: {"X-Requested-With": "fetch"}, signal: controller.signal
        });
        if (!response.ok) throw new Error("mode request failed");
    } catch {
        document.getElementById("mode-notice").textContent = "未确认提交结果，请刷新页面核对布防状态。";
    } finally {
        clearTimeout(timeout);
        sendingMode = false;
        syncModeButton();
    }
});

async function follow(signal) {
    while (!signal.aborted) {
        try {
            const poll = await fetch("/changes?since=" + revision, {signal, cache: "no-store"});
            if (!poll.ok) throw new Error("refresh unavailable");
            if ((await poll.text()) === revision) continue;
            const response = await fetch(location.href, {signal, cache: "no-store"});
            if (!response.ok) throw new Error("page unavailable");
            const next = new DOMParser().parseFromString(await response.text(), "text/html");
            if (signal.aborted) return;
            const confirmation = document.querySelector("#logs details[open]");
            if (confirmation) next.querySelector("#logs details").replaceWith(confirmation);
            const csrf = next.querySelector('[name="csrf"]').value;
            for (const current of document.querySelectorAll("#state, #delivery, #logs")) {
                current.replaceWith(next.getElementById(current.id));
            }
            document.querySelectorAll('[name="csrf"]').forEach(field => field.value = csrf);
            syncModeButton();
            revision = next.querySelector('meta[name="revision"]').content;
        } catch (error) {
            if (signal.aborted) return;
            await new Promise(resolve => setTimeout(resolve, 5000));
        }
    }
}

function observe() {
    active?.abort();
    if (!document.hidden) {
        syncModeButton();
        active = new AbortController();
        follow(active.signal);
    }
}
document.addEventListener("visibilitychange", observe);
window.addEventListener("pageshow", observe);
window.addEventListener("pagehide", () => active?.abort());
