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
document.querySelectorAll("[data-filter]").forEach(button => {
    button.addEventListener("click", () => {
        const filter = button.dataset.filter;
        let count = 0;
        document.querySelectorAll("[data-filter]").forEach(b => b.setAttribute("aria-pressed",String(b === button)));
        document.querySelectorAll("[data-plan]").forEach(card => {
            const d = card.dataset;
            card.hidden = !(filter === "all" || filter === d.plan.toLowerCase() ||
                (filter === "review" && d.review === "true") ||
                (filter === "unread" && d.unread === "true") ||
                (filter === "closed" && ["ENDED","STOPPED"].includes(d.plan)));
            if (!card.hidden) count++;
        });
        document.querySelector("#rx-empty").hidden = count > 0;
    });
});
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
