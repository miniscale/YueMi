require.config({
  baseUrl: "js",
  paths: {
    marked: "marked.min",
    markedHighlight: "marked-highlight.umd",
    highlight: "highlight.min",
  },
  shim: {
    marked: {
      exports: "marked",
    },
    markedHighlight: {
      exports: "markedHighlight",
    },
    highlight: {
      exports: "hljs",
    },
  },
});

require(["marked", "markedHighlight", "highlight"], (marked, mdhl, hljs) => {
  marked.use(
    mdhl.markedHighlight({
      langPrefix: "theme-vs2015-min hljs language-",
      highlight(code, lang) {
        const language = hljs.getLanguage(lang) ? lang : "txt";
        const result = hljs.highlight(code, { language });
        return result.value;
      },
    }),
  );

  const path = "/help/md/";
  const viewer = document.getElementById("mdviewer");
  let currentFile = "";
  let requestId = 0;

  function decode(value) {
    try {
      return decodeURIComponent(value);
    } catch (_) {
      return "";
    }
  }

  function validFile(file) {
    // Help documents are flat files; never let a hash escape help/md.
    return (
      file && file !== "." && file !== ".." && !/[\\/#?:%\x00-\x1f]/.test(file)
    );
  }

  function scrollToHeading() {
    const fragment = location.hash.slice(1).split("#").slice(1).join("#");
    const heading = document.getElementById(decode(fragment));
    if (heading && viewer.contains(heading)) heading.scrollIntoView();
  }

  function prepareDocument(file) {
    // Marked does not generate heading ids; keep Markdown fragments usable.
    viewer.querySelectorAll("h1, h2, h3, h4, h5, h6").forEach((heading) => {
      if (heading.id) return;
      const slug = heading.textContent
        .trim()
        .toLowerCase()
        .replace(/[^\p{L}\p{N}_\s-]/gu, "")
        .replace(/\s/g, "-");
      let id = slug;
      let suffix = 0;
      while (document.getElementById(id)) id = `${slug}-${++suffix}`;
      heading.id = id;
    });
    const hash = `#${encodeURIComponent(file)}`;
    viewer.querySelectorAll("a[href]").forEach((link) => {
      const href = link.getAttribute("href");
      if (href.startsWith("#")) {
        link.setAttribute(
          "href",
          `${hash}#${encodeURIComponent(decode(href.slice(1)))}`,
        );
        return;
      }
      const match = /^(?:\.\/)?([^/\\?#]+)\.md(?:#(.*))?$/i.exec(href);
      if (!match) return;
      const target = decode(match[1]);
      if (!validFile(target)) return;
      const fragment = match[2]
        ? `#${encodeURIComponent(decode(match[2]))}`
        : "";
      link.setAttribute("href", `#${encodeURIComponent(target)}${fragment}`);
    });
  }

  function loadDocument() {
    const file = decode(location.hash.slice(1).split("#")[0]).trim();
    if (!validFile(file)) {
      currentFile = "";
      ++requestId;
      return;
    }
    if (file === currentFile) {
      scrollToHeading();
      return;
    }
    currentFile = file;
    const id = ++requestId;
    fetch(`${path}${encodeURIComponent(file)}.md`)
      .then((response) => {
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        return response.text();
      })
      .then((md_text) => {
        // A slower previous navigation must not replace the current page.
        if (id !== requestId) return;
        viewer.innerHTML = marked.parse(md_text);
        prepareDocument(file);
        window.scrollTo(0, 0);
        scrollToHeading();
      })
      .catch(() => {
        if (id !== requestId) return;
        currentFile = "";
        viewer.textContent = "帮助文档加载失败，请检查链接或稍后重试。";
      });
  }

  window.addEventListener("hashchange", loadDocument);
  loadDocument();
});
