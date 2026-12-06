(() => {
  const ui = document.documentElement.dataset;
  const russian = document.documentElement.lang === "ru";
  const labels = russian
    ? { copy: "Копировать", copied: "Скопировано", manual: "Выделите и скопируйте текст", none: "Совпадений нет", unavailable: "Поиск временно недоступен", count: n => "Показано результатов: " + n }
    : { copy: "Copy", copied: "Copied", manual: "Select and copy the text", none: "No matches", unavailable: "Search is temporarily unavailable", count: n => "Results shown: " + n };
  const nav = document.querySelector(".sidebar details");
  const mobile = window.matchMedia("(max-width: 52rem)");
  const setNavigation = () => { nav.open = !mobile.matches; };
  setNavigation();
  mobile.addEventListener("change", setNavigation);

  const search = document.querySelector(".search");
  const form = search.querySelector("form");
  const input = form.elements.q;
  const status = search.querySelector("[role=status]");
  const results = search.querySelector("ol");
  const normalize = value => value.toLocaleLowerCase().replaceAll("ё", "е").normalize("NFC");
  let index;
  let request = 0;
  async function showResults() {
    const thisRequest = ++request;
    const terms = normalize(input.value).match(/[\p{L}\p{N}]+/gu) || [];
    results.replaceChildren();
    status.textContent = "";
    if (!terms.length) return;
    try {
      index ||= fetch(ui.index).then(response => {
        if (!response.ok) throw new Error("index");
        return response.json();
      });
      const entries = await index;
      if (thisRequest !== request) return;
      const matches = entries.map(entry => {
        const heading = normalize(entry.heading);
        const title = normalize(entry.title);
        const content = normalize(entry.text);
        const rank = terms.reduce((sum, term) => {
          if (sum < 0) return sum;
          if (heading.includes(term)) return sum + 5;
          if (title.includes(term)) return sum + 3;
          return content.includes(term) ? sum + 1 : -1;
        }, 0);
        return { entry, rank };
      }).filter(match => match.rank > 0).sort((a, b) => b.rank - a.rank).slice(0, 12);
      status.textContent = matches.length ? labels.count(matches.length) : labels.none;
      for (const { entry } of matches) {
        const row = document.createElement("li");
        const link = document.createElement("a");
        link.href = new URL(entry.href, new URL(ui.home, location.href));
        link.textContent = entry.heading ? entry.title + " · " + entry.heading : entry.title;
        row.append(link);
        results.append(row);
      }
    } catch {
      index = undefined;
      if (thisRequest === request) status.textContent = labels.unavailable;
    }
  }
  search.hidden = false;
  form.addEventListener("submit", event => { event.preventDefault(); showResults(); });
  input.addEventListener("search", () => { if (!input.value) showResults(); });

  for (const code of document.querySelectorAll("pre > code")) {
    const bar = document.createElement("div");
    bar.className = "copybar";
    const button = document.createElement("button");
    button.className = "copy";
    button.type = "button";
    button.textContent = labels.copy;
    const state = document.createElement("span");
    state.setAttribute("role", "status");
    bar.append(button, state);
    code.parentElement.before(bar);
    button.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(code.textContent);
        state.textContent = labels.copied;
      } catch {
        const range = document.createRange();
        range.selectNodeContents(code);
        const selection = window.getSelection();
        selection.removeAllRanges();
        selection.addRange(range);
        state.textContent = labels.manual;
      }
    });
  }

  const language = document.querySelector(".language");
  const updateLanguage = () => {
    language.href = language.getAttribute("data-page") +
      (location.hash && document.getElementById(location.hash.slice(1)) ? location.hash : "");
  };
  updateLanguage();
  window.addEventListener("hashchange", updateLanguage);

  if (ui.homePage && !document.getElementById(location.hash.slice(1))) {
    const legacy = { start: "quick-start", routing: "geo-routing", examples: "examples", dat: "databases", dns: "dns", transfer: "backup", limits: "compatibility", troubleshooting: "troubleshooting", project: "privacy" };
    const path = legacy[location.hash.slice(1)];
    if (path) location.replace("./" + path + "/");
  }
})();
