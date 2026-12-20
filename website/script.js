/* ClipList v3 */
const CLIPS = [
  {
    id: "devops",
    folder: "How-To",
    platform: "IG REEL",
    title: "DevOps Cheat Sheet",
    summary: "Complete roadmap covering Git, Linux, AWS, Docker & CI/CD.",
    grad: "linear-gradient(135deg, #0F172A, #334155)",
    links: [{ label: "roadmap.sh/devops", url: "https://roadmap.sh/devops" }],
    items: [
      { title: "git init", details: "Initialize local repo" },
      { title: "git clone", details: "Copy remote repo" },
      { title: "Amazon EC2", details: "Virtual cloud servers" },
    ],
    meta: "98 points",
  },
  {
    id: "tokyo",
    folder: "Travel",
    platform: "YT SHORT",
    title: "Tokyo Ramen Spots",
    summary: "Top local ramen and coffee bars around Shinjuku.",
    grad: "linear-gradient(135deg, #9A3412, #E14D43)",
    links: [{ label: "Google Maps List", url: "https://maps.google.com" }],
    items: [
      { title: "Fuunji Ramen", details: "Shinjuku tsukemen" },
      { title: "Afuri Ebisu", details: "Yuzu shio ramen" },
    ],
    meta: "5 points",
  },
  {
    id: "aitools",
    folder: "How-To",
    platform: "YT VIDEO",
    title: "5 Offline AI Apps",
    summary: "Run local LLMs and speech models on Android without cloud.",
    grad: "linear-gradient(135deg, #1E3A8A, #2563EB)",
    links: [{ label: "huggingface.co", url: "https://huggingface.co" }],
    items: [
      { title: "LiteRT-LM", details: "On-device Qwen & Gemma" },
      { title: "Sherpa-ONNX", details: "Offline Whisper audio" },
    ],
    meta: "5 points",
  },
  {
    id: "matcha",
    folder: "Travel",
    platform: "IG REEL",
    title: "Kyoto Cafe Guide",
    summary: "Must-visit matcha roasters and morning bakeries.",
    grad: "linear-gradient(135deg, #065F46, #10B981)",
    links: [{ label: "Saved Map", url: "https://maps.google.com" }],
    items: [
      { title: "Weekenders Coffee", details: "Hidden courtyard pour-over" },
      { title: "Ippodo Tea", details: "Traditional ceremonial whisking" },
    ],
    meta: "4 points",
  },
];

const CHAT_QA = [
  {
    id: "food",
    chip: "Food spots?",
    question: "Which ramen spots and cafes did I save?",
    brain: "Qwen 3 1.7B",
    answer:
      "You saved two food guides in Travel:<br>• <strong>Fuunji Ramen</strong> (Shinjuku tsukemen) &amp; <strong>Afuri Ebisu</strong> from <em>Tokyo Ramen Spots</em>.<br>• <strong>Weekenders Coffee</strong> &amp; <strong>Ippodo Tea</strong> from <em>Kyoto Cafe Guide</em>.",
    cites: [
      { id: "tokyo", title: "Tokyo Ramen Spots" },
      { id: "matcha", title: "Kyoto Cafe Guide" },
    ],
  },
  {
    id: "devops",
    chip: "DevOps links?",
    question: "What DevOps links or commands did I save?",
    brain: "Qwen 3 1.7B",
    answer:
      "From <em>DevOps Cheat Sheet</em>:<br>• Link: <strong>roadmap.sh/devops</strong><br>• Highlights: <code>git init</code>, <code>git clone</code>, Linux basics, and <strong>Amazon EC2</strong> cloud servers.",
    cites: [{ id: "devops", title: "DevOps Cheat Sheet" }],
  },
  {
    id: "tools",
    chip: "AI tools?",
    question: "Which offline AI tools did I save?",
    brain: "Gemma 4 E2B",
    answer:
      "In <em>5 Offline AI Apps</em> you saved:<br>• <strong>LiteRT-LM</strong> for local Qwen &amp; Gemma models.<br>• <strong>Sherpa-ONNX</strong> for offline Whisper speech transcription.<br>• Link: <strong>huggingface.co</strong>.",
    cites: [{ id: "aitools", title: "5 Offline AI Apps" }],
  },
];

const FOLDERS = ["All", "How-To", "Travel"];

let activeView = "home";
let activeFolder = "All";
let activeClipId = "devops";
let activeMode = "Auto";
let activeChatId = "food";
let demoDark = false;

const screenEl = document.getElementById("phone-screen");
const tabs = document.querySelectorAll(".demo-tab");

function renderPhone() {
  if (!screenEl) return;
  screenEl.classList.toggle("is-dark", demoDark);

  if (activeView === "home") {
    const modeStyle = demoDark
      ? {
          Auto: { icon: "✦", bg: "#113524", color: "#4ADE80" },
          Phone: { icon: "📱", bg: "#3B1A1E", color: "#F87171" },
          Laptop: { icon: "💻", bg: "#172554", color: "#60A5FA" },
          Cloud: { icon: "☁", bg: "#172554", color: "#60A5FA" },
        }[activeMode]
      : {
          Auto: { icon: "✦", bg: "#DCFCE7", color: "#15803D" },
          Phone: { icon: "📱", bg: "#FEECEB", color: "#E14D43" },
          Laptop: { icon: "💻", bg: "#E0ECFF", color: "#1D4ED8" },
          Cloud: { icon: "☁", bg: "#E0ECFF", color: "#1D4ED8" },
        }[activeMode];

    const visible = activeFolder === "All" ? CLIPS : CLIPS.filter((c) => c.folder === activeFolder);

    screenEl.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:9px;">
        <div class="m-statusbar"><span>9:41</span><span>5G • 🔋 98%</span></div>
        <div class="m-header">
          <div>
            <div class="m-title">My ClipList</div>
            <div style="font-size:0.62rem;color:var(--m-muted);">14 saved • ${activeMode} Mode</div>
          </div>
          <button class="m-theme-btn" onclick="toggleDemoTheme()" title="Toggle Light / Dark Mode" aria-label="Toggle Light or Dark Mode">
            ${demoDark ? "☀ Light" : "🌙 Dark"}
          </button>
        </div>
        <div class="m-search">🔍 Search points, folders &amp; links...</div>
        <div class="m-folders">
          ${FOLDERS.map((f) => `<button class="m-folder ${activeFolder === f ? "active" : ""}" onclick="selectDemoFolder('${f}')">${f}</button>`).join("")}
        </div>
        <div class="m-sec-row"><span>RECENT SAVES</span><span>All Platforms ▾</span></div>
        <div class="m-grid">
          ${visible.map((c) => `
            <button class="m-card" onclick="openDemoClip('${c.id}')">
              <div class="m-thumb" style="background:${c.grad};">
                <span class="m-badge">${c.platform}</span>
              </div>
              <div class="m-card-body">
                <div class="m-card-title">${c.title}</div>
                <div class="m-card-meta-row">
                  <div class="m-card-sub">${c.meta}</div>
                  <span class="m-video-pill">↗ Video</span>
                </div>
              </div>
            </button>
          `).join("")}
        </div>
      </div>
      <div>
        <div class="m-dock">
          <button class="m-dock-btn" style="background:${modeStyle.bg};color:${modeStyle.color};" onclick="cycleDemoMode()">
            ${modeStyle.icon} ${activeMode}
          </button>
          <button class="m-dock-btn m-dock-ask" onclick="openDemoChat()">
            ✦ Ask AI
          </button>
          <button class="m-dock-btn m-dock-save">
            + Save
          </button>
        </div>
        <div class="phone-gesture-bar"></div>
      </div>
    `;
  } else if (activeView === "chat") {
    const qa = CHAT_QA.find((q) => q.id === activeChatId) || CHAT_QA[0];
    screenEl.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:8px;">
        <div class="m-statusbar"><span>9:41</span><span>5G • 🔋 98%</span></div>
        <div class="c-topbar">
          <button class="c-back-btn" onclick="backToDemoHome()" aria-label="Back to Home">←</button>
          <div>
            <div class="c-top-title">ClipList AI Chat</div>
            <div class="c-top-sub">14 saved clips • ${qa.brain}</div>
          </div>
        </div>
        <div class="c-prompts">
          ${CHAT_QA.map((q) => `
            <button class="c-prompt-chip ${q.id === qa.id ? "active" : ""}" onclick="selectDemoChat('${q.id}')">${q.chip}</button>
          `).join("")}
        </div>
        <div class="c-thread">
          <div class="c-msg-user">${qa.question}</div>
          <div class="c-msg-bot">
            <span class="c-brain-pill">${qa.brain}</span>
            <div class="c-bot-text">${qa.answer}</div>
            <div class="c-cite-label">REFERENCED CLIPS</div>
            <div class="c-cite-row">
              ${qa.cites.map((cite) => `
                <button class="c-cite-chip" onclick="openDemoClip('${cite.id}')">▶ ${cite.title}</button>
              `).join("")}
            </div>
          </div>
        </div>
      </div>
      <div>
        <div class="c-composer">
          <span class="c-input-placeholder">Ask about your saved Reels...</span>
          <span class="c-send-btn">➤</span>
        </div>
        <div class="phone-gesture-bar"></div>
      </div>
    `;
  } else {
    const c = CLIPS.find((x) => x.id === activeClipId) || CLIPS[0];
    screenEl.innerHTML = `
      <div style="display:flex;flex-direction:column;gap:9px;">
        <div class="m-statusbar"><span>9:41</span><span>5G • 🔋 98%</span></div>
        <div style="display:flex;justify-content:space-between;align-items:center;font-size:0.75rem;">
          <span style="color:var(--coral);font-weight:700;cursor:pointer;" onclick="backToDemoHome()">← Back</span>
          <span style="color:var(--green);font-weight:700;">Offline ✓</span>
        </div>
        <div style="font-family:'Newsreader',Georgia,serif;font-weight:800;font-size:1.05rem;">${c.title}</div>
        <div class="d-card d-summary">
          <div class="d-label">Summary</div>
          <div>${c.summary}</div>
        </div>
        <div class="d-card">
          <div class="d-label">Original Video &amp; Links</div>
          ${c.links.map((l) => `<div style="font-weight:600;color:#1d4ed8;">↗ ${l.label}</div>`).join("")}
        </div>
        <div class="d-card">
          <div class="d-label">Key Points</div>
          ${c.items.map((it, i) => `
            <div class="d-pt">
              <span class="d-num">0${i + 1}</span>
              <div><strong>${it.title}</strong> — <span style="color:var(--muted);">${it.details}</span></div>
            </div>
          `).join("")}
        </div>
      </div>
      <div class="phone-gesture-bar"></div>
    `;
  }
}

function setActiveTab(view) {
  activeView = view;
  tabs.forEach((t) => {
    const active = t.dataset.view === view;
    t.classList.toggle("active", active);
    t.setAttribute("aria-selected", String(active));
  });
  renderPhone();
}

window.selectDemoFolder = (key) => { activeFolder = key; renderPhone(); };
window.openDemoClip = (id) => { activeClipId = id; setActiveTab("detail"); };
window.openDemoChat = () => { setActiveTab("chat"); };
window.selectDemoChat = (id) => { activeChatId = id; renderPhone(); };
window.backToDemoHome = () => { setActiveTab("home"); };
window.toggleDemoTheme = () => { demoDark = !demoDark; renderPhone(); };
window.cycleDemoMode = () => {
  const order = ["Auto", "Phone", "Laptop", "Cloud"];
  activeMode = order[(order.indexOf(activeMode) + 1) % order.length];
  renderPhone();
};

// How-To Tabs & Copy Buttons
const howtoTabs = document.querySelectorAll(".howto-tab");
const howtoPanels = document.querySelectorAll(".howto-panel");
howtoTabs.forEach((tab) => {
  tab.addEventListener("click", () => {
    const target = tab.dataset.howto;
    howtoTabs.forEach((t) => {
      const active = t.dataset.howto === target;
      t.classList.toggle("active", active);
      t.setAttribute("aria-selected", String(active));
    });
    howtoPanels.forEach((p) => {
      const match = p.dataset.howtoPanel === target;
      p.classList.toggle("active", match);
      p.hidden = !match;
    });
  });
});

document.querySelectorAll(".copy-btn").forEach((btn) => {
  btn.addEventListener("click", async () => {
    const text = btn.dataset.copy || "";
    try {
      await navigator.clipboard.writeText(text);
      const orig = btn.textContent;
      btn.textContent = "Copied!";
      setTimeout(() => { btn.textContent = orig; }, 1600);
    } catch {
      btn.textContent = "Select";
    }
  });
});

tabs.forEach((tab) => {
  tab.addEventListener("click", () => setActiveTab(tab.dataset.view));
});

// Interactive Routing Diagram Switcher
const routePills = document.querySelectorAll(".route-pill");
const routeCards = document.querySelectorAll(".route-card");
routePills.forEach((pill) => {
  pill.addEventListener("click", () => {
    const target = pill.dataset.route;
    routePills.forEach((p) => {
      const active = p.dataset.route === target;
      p.classList.toggle("active", active);
      p.setAttribute("aria-selected", String(active));
    });
    routeCards.forEach((c) => {
      c.classList.toggle("active", c.dataset.branch === target);
    });
  });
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

// Scroll Reveal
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
    { threshold: 0.1 },
  );
  revealEls.forEach((el) => obs.observe(el));
} else {
  revealEls.forEach((el) => el.classList.add("is-visible"));
}

// Sticky Mobile CTA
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

renderPhone();
