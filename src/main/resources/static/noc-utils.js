const API_ORIGIN = window.location.protocol === "file:" ? "http://localhost:8080" : "";
const API_BASE = `${API_ORIGIN}/api/tickets`;
const AUTH_BASE = `${API_ORIGIN}/api`;
const ADMIN_BASE = `${API_ORIGIN}/api/admin`;

// --- Theme (Day / Night Mode) ---
function applyTheme(theme) {
    const t = theme === "light" ? "light" : "dark";
    if (t === "light") {
        document.documentElement.setAttribute("data-theme", "light");
    } else {
        document.documentElement.removeAttribute("data-theme");
    }
    localStorage.setItem("portalTheme", t);
    const btn = document.getElementById("themeToggleBtn");
    if (btn) {
        btn.innerHTML = t === "light" ? "&#9790; Night" : "&#9728; Day";
        btn.title = t === "light" ? "Switch to Night Mode" : "Switch to Day Mode";
    }
    return t;
}

function initTheme() {
    const saved = localStorage.getItem("portalTheme") || "dark";
    return applyTheme(saved);
}

function toggleTheme(onAfterToggle) {
    const current = document.documentElement.getAttribute("data-theme") === "light" ? "light" : "dark";
    const next = applyTheme(current === "light" ? "dark" : "light");
    if (typeof onAfterToggle === "function") onAfterToggle(next);
}

// Run immediately to avoid flash
initTheme();

// --- General Helpers ---
function sameId(a, b) {
    if (a === null || a === undefined || b === null || b === undefined) return false;
    return Number(a) === Number(b);
}

function escapeHtml(str) {
    if (str === null || str === undefined) return "";
    return String(str)
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;")
        .replace(/'/g, "&#39;");
}

function getFirstName(fullName) {
    if (!fullName) return "there";
    return String(fullName).trim().split(/\s+/)[0];
}

function populateUserHeader(user, greetingSubId = "greetingSub", greetingNameId = "greetingName", userInfoId = "userInfo") {
    const first = getFirstName(user.FULL_NAME);
    const greetEl = document.getElementById(greetingNameId);
    if (greetEl) {
        greetEl.textContent = `Hi, ${first}`;
    }
    const subEl = document.getElementById(greetingSubId);
    if (subEl) {
        const parts = [user.FULL_NAME, user.EMAIL, user.DEPARTMENT, user.EMP_CODE].filter(Boolean);
        subEl.textContent = parts.join("  •  ");
    }
    const infoEl = document.getElementById(userInfoId);
    if (infoEl) {
        infoEl.textContent = `${user.FULL_NAME} | ${user.DEPARTMENT || user.ROLE}`;
    }
}

function renderPersonBlock(name, email, extraLine = "") {
    if (!name && !email) {
        return `<span class="reporter-meta">Unassigned</span>`;
    }
    const safeName = escapeHtml(name || "Unknown");
    const emailHtml = email
        ? `<div><a class="person-email" href="mailto:${encodeURIComponent(email)}" onclick="event.stopPropagation();">${escapeHtml(email)}</a></div>`
        : "";
    const extraHtml = extraLine
        ? `<div class="reporter-meta">${escapeHtml(extraLine)}</div>`
        : "";
    return `<div class="reporter-name">${safeName}</div>${emailHtml}${extraHtml}`;
}

function parseTitleCategory(rawTitle) {
    const title = rawTitle || "";
    const match = title.match(/^\[([^\]]+)\]\s*(.*)$/);
    if (match) {
        return { category: match[1], cleanTitle: match[2] || title };
    }
    return { category: null, cleanTitle: title };
}

function formatTimestamp(ts) {
    if (!ts) return "—";
    const d = new Date(ts);
    if (isNaN(d.getTime())) return String(ts);
    return d.toLocaleString(undefined, {
        month: "short", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false
    });
}

function isTicketBreached(ticket) {
    if (ticket.STATUS === "RESOLVED" || ticket.STATUS === "CLOSED") return false;
    if (ticket.SLA_STATUS === "BREACHED") return true;
    if (ticket.SLA_DUE_AT) {
        const due = new Date(ticket.SLA_DUE_AT).getTime();
        if (!isNaN(due) && Date.now() > due) return true;
    }
    return false;
}

function getSlaCountdown(ticket) {
    if (ticket.STATUS === "RESOLVED" || ticket.STATUS === "CLOSED") {
        return { text: "SLA Closed", cls: "timer-done" };
    }
    if (!ticket.SLA_DUE_AT) {
        return { text: "No SLA", cls: "timer-done" };
    }
    const dueMs = new Date(ticket.SLA_DUE_AT).getTime();
    if (isNaN(dueMs)) return { text: "—", cls: "timer-done" };

    const diffMs = dueMs - Date.now();
    const absSec = Math.floor(Math.abs(diffMs) / 1000);
    const days = Math.floor(absSec / 86400);
    const hours = Math.floor((absSec % 86400) / 3600);
    const mins = Math.floor((absSec % 3600) / 60);
    const secs = absSec % 60;

    const pad = n => String(n).padStart(2, "0");
    let parts = "";
    if (days > 0) parts = `${days}d ${pad(hours)}h ${pad(mins)}m`;
    else if (hours > 0) parts = `${pad(hours)}h ${pad(mins)}m ${pad(secs)}s`;
    else parts = `${pad(mins)}m ${pad(secs)}s`;

    if (diffMs < 0) {
        return { text: `Overdue by ${parts}`, cls: "timer-overdue" };
    }
    const warn = diffMs < 60 * 60 * 1000;
    return { text: `${parts} left`, cls: warn ? "timer-warn" : "timer-ok" };
}

function renderPriorityBadge(priority) {
    const p = (priority || "MEDIUM").toUpperCase();
    const cls = p === "HIGH" ? "badge-high" : p === "LOW" ? "badge-low" : "badge-medium";
    return `<span class="noc-badge ${cls}">${escapeHtml(p)}</span>`;
}

function renderStatusBadge(status) {
    const s = (status || "OPEN").toUpperCase();
    const cls = s === "RESOLVED" || s === "CLOSED" ? "badge-resolved"
        : s === "IN_PROGRESS" ? "badge-progress" : "badge-open";
    return `<span class="noc-badge ${cls}">${escapeHtml(s.replace("_", " "))}</span>`;
}

function renderSlaCell(ticket) {
    const breached = isTicketBreached(ticket);
    const badge = (ticket.STATUS === "RESOLVED" || ticket.STATUS === "CLOSED")
        ? `<span class="noc-badge badge-ontime">MET / CLOSED</span>`
        : breached
            ? `<span class="noc-badge badge-breached">BREACHED</span>`
            : `<span class="noc-badge badge-ontime">ON TIME</span>`;

    const cd = getSlaCountdown(ticket);
    const dueStr = formatTimestamp(ticket.SLA_DUE_AT);
    return `
        <div>${badge}</div>
        <span class="sla-timer ${cd.cls}" data-sla-due="${escapeHtml(ticket.SLA_DUE_AT || "")}" data-sla-status="${escapeHtml(ticket.STATUS || "")}">${cd.text}</span>
        <div class="reporter-meta">Due: ${dueStr}</div>
    `;
}

function tickAllCountdowns() {
    document.querySelectorAll(".sla-timer[data-sla-due]").forEach(el => {
        const fakeTicket = {
            SLA_DUE_AT: el.getAttribute("data-sla-due"),
            STATUS: el.getAttribute("data-sla-status")
        };
        const cd = getSlaCountdown(fakeTicket);
        el.textContent = cd.text;
        el.className = `sla-timer ${cd.cls}`;
    });
}

function rowAccentClass(ticket) {
    if (isTicketBreached(ticket)) return "row-breached";
    if ((ticket.PRIORITY || "").toUpperCase() === "HIGH" && ticket.STATUS !== "RESOLVED" && ticket.STATUS !== "CLOSED") return "row-high";
    return "";
}

function showNocAlert(boxId, message, type = "success", durationMs = 5500) {
    const box = document.getElementById(boxId);
    if (!box) return;
    box.className = `noc-alert noc-alert-${type} mb-3`;
    box.textContent = message;
    box.classList.remove("d-none");
    clearTimeout(box._timer);
    if (durationMs > 0) {
        box._timer = setTimeout(() => box.classList.add("d-none"), durationMs);
    }
}

function createAutoSync(fetchFn, badgeId, intervalSec = 30) {
    let lastUpdated = Date.now();

    async function trigger() {
        await fetchFn();
        lastUpdated = Date.now();
        updateLabel();
    }

    function updateLabel() {
        const el = document.getElementById(badgeId);
        if (!el) return;
        const sec = Math.max(0, Math.floor((Date.now() - lastUpdated) / 1000));
        el.innerHTML = `<span class="sync-dot"></span> LIVE &bull; Updated ${sec}s ago`;
    }

    setInterval(() => {
        updateLabel();
        tickAllCountdowns();
    }, 1000);

    setInterval(() => {
        trigger();
    }, intervalSec * 1000);

    return { trigger };
}
