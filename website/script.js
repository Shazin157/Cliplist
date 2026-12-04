const CLIPS = [
  {
    id: "devops",
    folder: "How-To",
    platform: "IG REEL",
    creator: "@techbabecodes",
    title: "DevOps Cheat Sheet & Essential Tools",
    summary: "Complete beginner roadmap covering Git commands, Linux basics, AWS services, Docker, Kubernetes, and CI/CD pipelines.",
    grad: "linear-gradient(135deg, #1E293B, #2563EB)",
    links: [
      { label: "Roadmap.sh DevOps", url: "https://roadmap.sh/devops" },
    ],
    group: "Master Git",
    items: [
      { title: "git init", details: "Initialize a new local repository" },
      { title: "git clone", details: "Copy an existing remote repository" },
      { title: "git rebase", details: "Reapply commits cleanly on another branch" },
    ],
    meta: "98 key points",
  },
  {
    id: "swe",
    folder: "Tools & AI",
    platform: "YOUTUBE",
    creator: "TechWithTim",
    title: "Software Engineer Roadmap 2026",
    summary: "Step-by-step guide covering one core language, CS fundamentals, Git & SQL, backend APIs, and shipping portfolio projects.",
    grad: "linear-gradient(135deg, #1D4ED8, #0EA5E9)",
    links: [
      { label: "roadmap.sh", url: "https://roadmap.sh" },
      { label: "neetcode.io", url: "https://neetcode.io" },
    ],
    group: "Core Milestones",
    items: [
      { title: "Pick One Core Language", details: "Master Python, TypeScript, or Go deeply" },
      { title: "Learn Git & SQL Early", details: "Essential daily engineering workflow skills" },
    ],
    meta: "7 key points",
  },
  {
    id: "tokyo",
    folder: "Travel",
    platform: "YT SHORT",
    creator: "Nomad Eats",
    title: "5 Hidden Tokyo Ramen & Coffee Spots",
    summary: "Local favorite ramen shops and specialty pour-over bars around Shinjuku, Ebisu, and Shimokitazawa.",
    grad: "linear-gradient(135deg, #C2410C, #F59E0B)",
    links: [{ label: "Saved Google Maps", url: "https://maps.google.com" }],
    group: "Shinjuku & Shibuya",
    items: [
      { title: "Fuunji Ramen", details: "Rich chicken-seafood tsukemen" },
      { title: "Afuri Ebisu", details: "Light yuzu shio ramen" },
    ],
    meta: "5 key points",
  },
  {
    id: "ai",
    folder: "Tools & AI",
    platform: "CAROUSEL",
    creator: "@devstack",
    title: "Free Local AI & OCR Stack",
    summary: "Open-source tools extracted across carousel slides for offline transcription and vision scanning.",
    grad: "linear-gradient(135deg, #6D28D9, #E14D43)",
    links: [{ label: "ollama.com", url: "https://ollama.com" }],
    group: "Tools Mentioned",
    items: [
      { title: "Ollama", details: "Run local LLMs for free" },
      { title: "Faster-Whisper", details: "Fast offline speech transcription" },
    ],
    meta: "4 key points",
  },
];

const FOLDERS = [
  { key: "All", icon: "🗂️", label: "All Clips" },
  { key: "How-To", icon: "⚡", label: "How-To" },
  { key: "Tools & AI", icon: "💻", label: "Tools & AI" },
  { key: "Travel", icon: "🍜", label: "Travel" },
];

let activeView = "home";
let activeFolder = "All";
let activeClipId = "devops";
let activeMode = "Laptop";

const screenEl = document.getElementById("phone-screen");
const tabs = document.querySelectorAll(".demo-tab");

function renderPhone() {
  if (!screenEl) return;

  if (activeView === "home") {
    const modeStyle = {
      Laptop: { icon: "💻", bg: "#FEECEB", color: "#E14D43" },
      Cloud: { icon: "☁", bg: "#DBEAFE", color: "#2563EB" },
      Auto: { icon: "✦", bg: "#DCFCE7", color: "#15803D" },
    }[activeMode];

    const visible = activeFolder === "All" ? CLIPS : CLIPS.filter((c) => c.folder === activeFolder);

    const foldersHtml = FOLDERS.map((f) => {
      const count = f.key === "All" ? CLIPS.length : CLIPS.filter((c) => c.folder === f.key).length;
      return `
        <button class="m-folder ${activeFolder === f.key ? "active" : ""}" onclick="selectDemoFolder('${f.key}')">
          <div>${f.icon}</div>
          <div class="m-folder-name">${f.label}</div>
          <div class="m-folder-count">${count} clips</div>
        </button>
      `;
    }).join("");

    const gridHtml = visible.map((c) => `
      <button class="m-card" onclick="openDemoClip('${c.id}')">
        <div class="m-card-thumb" style="background:${c.grad};">
          <span class="m-plat-badge">${c.platform}</span>
          <span class="m-off-badge">Offline ✓</span>
        </div>
        <div class="m-card-body">
          <div class="m-card-title">${c.title}</div>
          <div class="m-card-meta">${c.meta}</div>
        </div>
      </button>
    `).join("");

    screenEl.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:10px;">
        <div class="m-header">
          <div>
            <div class="m-title">My ClipList</div>
            <div class="m-sub">${CLIPS.length} saved • Synced</div>
          </div>
          <div class="m-actions">
            <button class="m-mode-pill" style="background:${modeStyle.bg};color:${modeStyle.color};" onclick="cycleDemoMode()">
              <span>${modeStyle.icon}</span><span>${activeMode}</span>
            </button>
            <span class="m-icon-btn">⚙</span>
          </div>
        </div>
        <div class="m-search">🔍 Search folders, points &amp; links...</div>
        <div class="m-folders">${foldersHtml}</div>
        <div class="m-grid">${gridHtml}</div>
      </div>
      <div class="m-fab-row"><span class="m-fab">+ Save Link</span></div>
    `;
  } else {
    const c = CLIPS.find((x) => x.id === activeClipId) || CLIPS[0];
    const linksHtml = c.links.map((l) => `
      <a class="d-link" href="${l.url}" target="_blank" rel="noopener">
        <div><strong>${l.label}</strong><small>${l.url}</small></div>
        <span style="color:var(--cobalt);font-weight:700;">↗</span>
      </a>
    `).join("");

    const ptsHtml = c.items.map((item, idx) => `
      <div class="d-pt-row">
        <span class="d-num">${String(idx + 1).padStart(2, "0")}</span>
        <div>
          <div style="font-weight:700;">${item.title}</div>
          <div style="color:var(--muted);font-size:0.7rem;">${item.details}</div>
        </div>
      </div>
    `).join("");

    screenEl.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:10px;">
        <div class="d-topbar">
          <span class="d-back" onclick="backToDemoHome()">← ${c.folder}</span>
          <span style="color:var(--muted);">↗  📋  ↻</span>
        </div>
        <div class="d-box" style="display:flex;gap:10px;align-items:center;">
          <div style="width:52px;height:52px;border-radius:10px;background:${c.grad};flex-shrink:0;"></div>
          <div>
            <div style="font-family:'Newsreader',Georgia,serif;font-weight:700;font-size:0.95rem;line-height:1.15;">${c.title}</div>
            <div style="margin-top:4px;display:flex;gap:5px;font-size:0.65rem;flex-wrap:wrap;">
              <span style="background:#eff3f9;color:var(--muted);padding:2px 6px;border-radius:99px;">${c.creator}</span>
              <span style="background:var(--offline-bg);color:var(--offline-text);padding:2px 6px;border-radius:99px;font-weight:700;">Offline ✓</span>
            </div>
          </div>
        </div>
        <div class="d-box d-summary">
          <div class="d-label" style="color:var(--coral);">Summary</div>
          <div style="font-size:0.76rem;">${c.summary}</div>
        </div>
        <div class="d-box" style="display:flex;flex-direction:column;gap:6px;">
          <div class="d-label" style="color:var(--cobalt);">Links &amp; Websites (${c.links.length})</div>
          ${linksHtml}
        </div>
        <div class="d-box">
          <div class="d-label" style="color:var(--cobalt);">${c.group} (${c.items.length})</div>
          ${ptsHtml}
        </div>
      </div>
    `;
  }
}

function setActiveTab(view) {
  activeView = view;
  tabs.forEach((t) => {
    const active = t.dataset.view === view;
    t.classList.toggle("active", active);
    t.setAttribute("aria-selected", active ? "true" : "false");
  });
  renderPhone();
}

window.selectDemoFolder = (key) => { activeFolder = key; renderPhone(); };
window.openDemoClip = (id) => { activeClipId = id; setActiveTab("detail"); };
window.backToDemoHome = () => { setActiveTab("home"); };
window.cycleDemoMode = () => {
  const order = ["Laptop", "Cloud", "Auto"];
  activeMode = order[(order.indexOf(activeMode) + 1) % order.length];
  renderPhone();
};

tabs.forEach((tab) => {
  tab.addEventListener("click", () => setActiveTab(tab.dataset.view));
});

// Mobile Drawer Menu
const menuBtn = document.getElementById("menu-toggle");
const drawer = document.getElementById("mobile-drawer");
if (menuBtn && drawer) {
  menuBtn.addEventListener("click", () => {
    const expanded = menuBtn.getAttribute("aria-expanded") === "true";
    menuBtn.setAttribute("aria-expanded", String(!expanded));
    drawer.hidden = expanded;
  });
  drawer.querySelectorAll("a").forEach((link) => {
    link.addEventListener("click", () => {
      menuBtn.setAttribute("aria-expanded", "false");
      drawer.hidden = true;
    });
  });
}

// Scroll Reveal Animations
const revealEls = document.querySelectorAll(".reveal");
if ("IntersectionObserver" in window) {
  const obs = new IntersectionObserver(
    (entries) => {
      entries.forEach((entry) => {
        if (entry.isIntersecting) {
          entry.target.classList.add("is-visible");
          obs.unobserve(entry.target);
        }
      });
    },
    { threshold: 0.12 },
  );
  revealEls.forEach((el) => obs.observe(el));
} else {
  revealEls.forEach((el) => el.classList.add("is-visible"));
}

// Dynamic Sticky Bottom CTA on Mobile
const heroCta = document.getElementById("hero-cta-anchor");
const stickyCta = document.getElementById("mobile-sticky-cta");
if (heroCta && stickyCta && "IntersectionObserver" in window) {
  const ctaObs = new IntersectionObserver(
    ([entry]) => {
      const show = !entry.isIntersecting && window.scrollY > 120;
      stickyCta.classList.toggle("visible", show);
      stickyCta.setAttribute("aria-hidden", String(!show));
    },
    { threshold: 0 },
  );
  ctaObs.observe(heroCta);
}

// Copy Setup Commands
document.querySelectorAll(".copy-btn").forEach((btn) => {
  btn.addEventListener("click", async () => {
    const target = document.getElementById(btn.dataset.copyTarget);
    if (!target) return;
    try {
      await navigator.clipboard.writeText(target.textContent.trim());
      const prev = btn.textContent;
      btn.textContent = "Copied!";
      setTimeout(() => (btn.textContent = prev), 1400);
    } catch {
      btn.textContent = "Copy failed";
    }
  });
});

renderPhone();
