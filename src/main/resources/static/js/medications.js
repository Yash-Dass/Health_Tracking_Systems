// Only presentation logic lives here. All state and timing checks run on the server.
"use strict";
document.querySelectorAll("[data-rule]").forEach(group => {
    const selector = group.querySelector("select[name=kind]");
    const update = () => {
        group.querySelectorAll("[data-kind]").forEach(field => {
            field.hidden = field.dataset.kind !== selector.value;
            field.querySelectorAll("input,select,textarea").forEach(input => input.disabled = field.hidden);
        });
    };
    const start = group.querySelector("[name=from]");
    const reset = group.querySelector("[data-start-now]");
    if (start && reset) {
        const sync = () => {
            reset.hidden = !start.value;
            group.querySelector("[data-start-note]").textContent = start.value
                ? "This time must still be in the future when signed."
                : "Starts when signed. Enter a date only to schedule a future start.";
        };
        start.addEventListener("input",sync);
        reset.addEventListener("click",() => {
            start.value = "";
            start.dispatchEvent(new Event("input",{bubbles:true}));
            start.focus();
        });
        sync();
    }
    const unit = group.querySelector("select[name=unit]");
    if (unit) {
        const sync = () => group.querySelector("input[name=minutes]").max = unit.value==="HOURS" ? "8760" : "525600";
        unit.addEventListener("change",sync);
        sync();
    }
    selector.addEventListener("change", update);
    update();
});
document.querySelectorAll("[data-decision]").forEach(form => {
    const choice = form.querySelector("select[name=action]");
    const extra = form.querySelector("[data-replacement]");
    const update = () => {
        extra.hidden = !["RESUME","REPLACE"].includes(choice.value);
        extra.querySelectorAll("input,select,textarea").forEach(el => el.disabled = extra.hidden);
        if (!extra.hidden) extra.querySelector("select[name=kind]").dispatchEvent(new Event("change"));
    };
    choice.addEventListener("change",update);
    update();
});
// Refresh history restores without disturbing unsaved edits on other pages.
if (document.querySelector("[data-plan-list]")) {
    window.addEventListener("pageshow", event => {
        if (event.persisted) window.location.reload();
    });
}
document.querySelectorAll("[data-back]").forEach(b => b.addEventListener("click", () => history.back()));

// The chart itself never reloads while the patient is typing.
const reminders = document.querySelector("[data-reminders]");
if (reminders) {
    let busy = false;
    const poll = async () => {
        if (document.hidden || busy) return;
        busy = true;
        try {
            const response = await fetch(reminders.dataset.reminders,
                {cache:"no-store", headers:{"Accept":"application/json"}, redirect:"error"});
            if (!response.ok) throw new Error("Unavailable");
            const messages = await response.json();
            if (JSON.stringify(messages) !== reminders.dataset.last) {
                reminders.replaceChildren(...messages.map(text => {
                    const item = document.createElement("p");
                    item.className = "rx-saved";
                    item.textContent = text;
                    return item;
                }));
                reminders.dataset.last = JSON.stringify(messages);
            }
        } catch {
            reminders.textContent = "Live reminders unavailable. Refresh or sign in again.";
            delete reminders.dataset.last;
        } finally { busy = false; }
    };
    poll();
    setInterval(poll,30000);
    document.addEventListener("visibilitychange",poll);
}

// Keep the invalid draft and error together, even after a browser restores its scroll position.
const alertBox = document.querySelector("[data-edit-alert]");
if (alertBox) {
    alertBox.focus();
    alertBox.scrollIntoView({block:"center"});
    const form = document.querySelector(".rx form.rx-panel");
    form?.addEventListener("input", () => {
        alertBox.hidden = true;
        const nearButton = form.querySelector("[data-edit-warning]");
        if (nearButton) nearButton.hidden = true;
    },{once:true});
}
document.querySelectorAll(".rx-dose-form form").forEach(form => {
    const outcome = form.querySelector("[name=outcome]");
    const actual = form.querySelector("[data-actual]");
    const sync = () => {
        actual.hidden = outcome.value !== "TAKEN";
        actual.querySelector("input").disabled = actual.hidden;
    };
    outcome.addEventListener("change",sync);
    sync();
});
// Keep the page stable during entry. Recalculate against the server's elapsed time on tab return.
const next = document.querySelector("[data-next-in]");
if (next) {
    const refresh = next.querySelector("[data-refresh-log]");
    refresh.addEventListener("click", event => {
        if (refresh.href === window.location.href) {
            event.preventDefault();
            window.location.reload();
        }
    });
    const at = performance.now() + Number(next.dataset.nextIn)*1000;
    let timer;
    const check = () => {
        clearTimeout(timer);
        const left = at - performance.now();
        if (left > 0) { timer = setTimeout(check, Math.min(left, 3600000)); return; }
        next.querySelector("[data-upcoming]").hidden = true;
        next.querySelector("[data-arrived]").hidden = false;
    };
    document.addEventListener("visibilitychange",check);
    check();
}
