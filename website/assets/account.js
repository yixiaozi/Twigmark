(function () {
  var TOKEN_KEY = "twigmarkToken";
  var files = [];
  var commits = [];
  var cwd = "";
  var trail = [""];
  var trailAt = 0;
  var openFolders = { "": true };
  var token = localStorage.getItem(TOKEN_KEY) || "";

  var loginCard = document.getElementById("login-card");
  var sessionCard = document.getElementById("session-card");
  var loginStatus = document.getElementById("login-status");
  var workStatus = document.getElementById("work-status");
  var who = document.getElementById("who");
  var fileRows = document.getElementById("file-rows");
  var fileCount = document.getElementById("file-count");
  var historyList = document.getElementById("history");
  var queryBox = document.getElementById("file-query");
  var crumbs = document.getElementById("crumbs");
  var tree = document.getElementById("folder-tree");
  var mcpPane = document.getElementById("mcp-pane");
  var mcpUrl = document.getElementById("mcp-url");
  var mcpConfig = document.getElementById("mcp-config");
  var tokenOnce = document.getElementById("token-once");
  var tokenList = document.getElementById("token-list");

  mcpUrl.value = location.origin + "/mcp";

  function setStatus(node, text, kind) {
    node.textContent = text || "";
    node.classList.toggle("is-ok", kind === "ok");
    node.classList.toggle("is-error", kind === "error");
  }

  function encodePath(rel) {
    return String(rel)
      .split("/")
      .map(function (part) {
        return encodeURIComponent(part);
      })
      .join("/");
  }

  function authHeaders(extra) {
    var headers = extra || {};
    headers.Authorization = "Bearer " + token;
    return headers;
  }

  async function api(path, options) {
    var response = await fetch(path, options);
    var type = response.headers.get("content-type") || "";
    var body = type.indexOf("application/json") >= 0 ? await response.json() : await response.arrayBuffer();
    if (response.status === 401) {
      localStorage.removeItem(TOKEN_KEY);
      token = "";
      showLogin("登录已失效，请重新登录");
      throw new Error("unauthorized");
    }
    if (!response.ok) {
      var message = body && body.message ? body.message : "请求失败 (" + response.status + ")";
      throw new Error(message);
    }
    return body;
  }

  function showLogin(message) {
    loginCard.hidden = false;
    sessionCard.hidden = true;
    document.getElementById("logout").hidden = true;
    who.textContent = "";
    setStatus(loginStatus, message || "", message ? "error" : "");
  }

  function formatSize(bytes) {
    var n = Number(bytes) || 0;
    if (n < 1024) return n + " B";
    if (n < 1024 * 1024) return (n / 1024).toFixed(n < 10240 ? 1 : 0) + " KB";
    return (n / (1024 * 1024)).toFixed(1) + " MB";
  }

  function formatTime(seconds) {
    var n = Number(seconds) || 0;
    if (!n) return "";
    var date = new Date(n > 100000000000 ? n : n * 1000);
    var y = date.getFullYear();
    var m = String(date.getMonth() + 1).padStart(2, "0");
    var d = String(date.getDate()).padStart(2, "0");
    var hh = String(date.getHours()).padStart(2, "0");
    var mm = String(date.getMinutes()).padStart(2, "0");
    return y + "-" + m + "-" + d + " " + hh + ":" + mm;
  }

  function parentOf(path) {
    if (!path) return "";
    var cut = path.lastIndexOf("/");
    return cut < 0 ? "" : path.slice(0, cut);
  }

  function baseName(path) {
    var cut = path.lastIndexOf("/");
    return cut < 0 ? path : path.slice(cut + 1);
  }

  function folderIndex() {
    var folders = { "": [] };
    files.forEach(function (file) {
      var parts = String(file.path || "").split("/");
      var acc = "";
      for (var i = 0; i < parts.length - 1; i++) {
        var parent = acc;
        acc = acc ? acc + "/" + parts[i] : parts[i];
        if (!folders[acc]) folders[acc] = [];
        if (folders[parent].indexOf(acc) < 0) folders[parent].push(acc);
      }
    });
    Object.keys(folders).forEach(function (key) {
      folders[key].sort(function (a, b) {
        return baseName(a).localeCompare(baseName(b), "zh");
      });
    });
    return folders;
  }

  function listing(dir) {
    var prefix = dir ? dir + "/" : "";
    var folders = {};
    var items = [];
    files.forEach(function (file) {
      var rel = String(file.path || "");
      if (dir && rel !== dir && rel.indexOf(prefix) !== 0) return;
      var rest = prefix ? rel.slice(prefix.length) : rel;
      if (!rest) return;
      var slash = rest.indexOf("/");
      if (slash >= 0) {
        var name = rest.slice(0, slash);
        var path = prefix + name;
        folders[path] = (folders[path] || 0) + 1;
        return;
      }
      items.push(file);
    });
    var folderRows = Object.keys(folders)
      .sort(function (a, b) {
        return baseName(a).localeCompare(baseName(b), "zh");
      })
      .map(function (path) {
        return { kind: "folder", path: path, name: baseName(path), items: folders[path] };
      });
    items.sort(function (a, b) {
      return String(a.name || baseName(a.path)).localeCompare(String(b.name || baseName(b.path)), "zh");
    });
    return folderRows.concat(
      items.map(function (file) {
        return {
          kind: "file",
          path: file.path,
          name: file.name || baseName(file.path),
          size: file.size,
          updatedAt: file.updatedAt,
        };
      })
    );
  }

  function searchHits() {
    var q = (queryBox.value || "").trim().toLowerCase();
    if (!q) return null;
    return files
      .filter(function (file) {
        return String(file.path || "").toLowerCase().indexOf(q) >= 0;
      })
      .slice(0, 300)
      .map(function (file) {
        return {
          kind: "file",
          path: file.path,
          name: file.path,
          size: file.size,
          updatedAt: file.updatedAt,
        };
      });
  }

  function go(path, record) {
    cwd = path || "";
    if (record) {
      trail = trail.slice(0, trailAt + 1);
      if (trail[trail.length - 1] !== cwd) trail.push(cwd);
      trailAt = trail.length - 1;
    }
    var cursor = parentOf(cwd);
    openFolders[""] = true;
    while (cursor) {
      openFolders[cursor] = true;
      cursor = parentOf(cursor);
    }
    if (openFolders[cwd] === undefined) openFolders[cwd] = true;
    render();
  }

  function renderCrumbs() {
    crumbs.innerHTML = "";
    var q = (queryBox.value || "").trim();
    if (q) {
      var searching = document.createElement("span");
      searching.textContent = "搜索「" + q + "」";
      crumbs.appendChild(searching);
      return;
    }
    var root = document.createElement("button");
    root.type = "button";
    root.textContent = "资料库";
    root.addEventListener("click", function () {
      go("", true);
    });
    crumbs.appendChild(root);
    if (!cwd) return;
    var acc = "";
    cwd.split("/").forEach(function (part) {
      acc = acc ? acc + "/" + part : part;
      var sep = document.createElement("span");
      sep.className = "explorer-sep";
      sep.textContent = "›";
      var button = document.createElement("button");
      button.type = "button";
      button.textContent = part;
      var target = acc;
      button.addEventListener("click", function () {
        go(target, true);
      });
      crumbs.appendChild(sep);
      crumbs.appendChild(button);
    });
  }

  function renderTree() {
    var folders = folderIndex();
    tree.innerHTML = "";
    tree.appendChild(treeNode(folders, "", "资料库", 0));
  }

  function treeNode(folders, path, label, depth) {
    var wrap = document.createElement("div");
    var row = document.createElement("button");
    row.type = "button";
    row.className = "tree-row" + (path === cwd && !(queryBox.value || "").trim() ? " is-current" : "");
    row.style.paddingLeft = 8 + depth * 14 + "px";
    var children = folders[path] || [];
    var mark = document.createElement("span");
    mark.className = "tree-mark";
    mark.textContent = children.length ? (openFolders[path] ? "▾" : "▸") : "";
    var name = document.createElement("span");
    name.textContent = label;
    row.appendChild(mark);
    row.appendChild(name);
    row.addEventListener("click", function () {
      if (children.length && path === cwd) openFolders[path] = !openFolders[path];
      else openFolders[path] = true;
      queryBox.value = "";
      go(path, true);
    });
    wrap.appendChild(row);
    if (openFolders[path]) {
      children.forEach(function (child) {
        wrap.appendChild(treeNode(folders, child, baseName(child), depth + 1));
      });
    }
    return wrap;
  }

  function renderList() {
    var hits = searchHits();
    var rows = hits || listing(cwd);
    fileRows.innerHTML = "";
    if (!rows.length) {
      var empty = document.createElement("tr");
      var cell = document.createElement("td");
      cell.colSpan = 4;
      cell.className = "explorer-empty";
      cell.textContent = files.length
        ? hits
          ? "没有匹配的文件"
          : "这个文件夹是空的"
        : "资料库还是空的。桌面端推送提交完成后，文件会出现在这里。";
      empty.appendChild(cell);
      fileRows.appendChild(empty);
    }
    rows.forEach(function (row) {
      var tr = document.createElement("tr");
      tr.className = row.kind === "folder" ? "is-folder" : "is-file";
      var nameCell = document.createElement("td");
      var icon = document.createElement("span");
      icon.className = row.kind === "folder" ? "kind kind-folder" : "kind kind-file";
      if (row.kind === "file" && /\.mm$/i.test(row.path)) icon.className = "kind kind-map";
      var label = document.createElement("span");
      label.textContent = row.name;
      nameCell.appendChild(icon);
      nameCell.appendChild(label);
      var timeCell = document.createElement("td");
      timeCell.textContent = row.kind === "file" ? formatTime(row.updatedAt) : "";
      var sizeCell = document.createElement("td");
      sizeCell.textContent = row.kind === "folder" ? row.items + " 项" : formatSize(row.size);
      var actionCell = document.createElement("td");
      if (row.kind === "file") {
        actionCell.appendChild(actionButton("下载", function () {
          downloadFile(row.path);
        }));
        actionCell.appendChild(actionButton("删除", function () {
          deleteFile(row.path);
        }));
      }
      tr.appendChild(nameCell);
      tr.appendChild(timeCell);
      tr.appendChild(sizeCell);
      tr.appendChild(actionCell);
      tr.addEventListener("dblclick", function () {
        if (row.kind === "folder") {
          queryBox.value = "";
          go(row.path, true);
        } else {
          downloadFile(row.path);
        }
      });
      fileRows.appendChild(tr);
    });
    var shown = hits ? rows.length : listing(cwd).length;
    var countText = hits
      ? "找到 " + rows.length + " 个" + (rows.length >= 300 ? "，只显示前 300 个" : "")
      : shown + " 项";
    fileCount.textContent = "共 " + files.length + " 个文件 · 当前位置 " + countText;
  }

  function actionButton(label, onClick) {
    var button = document.createElement("button");
    button.type = "button";
    button.className = "btn btn-tiny";
    button.textContent = label;
    button.addEventListener("click", function (event) {
      event.stopPropagation();
      onClick();
    });
    return button;
  }

  function renderHistoryLine() {
    var button = document.getElementById("history-toggle");
    if (!commits.length) {
      button.textContent = "还没有同步记录";
      return;
    }
    var latest = commits[0];
    button.textContent =
      formatTime(latest.createdAt) +
      "  " +
      (latest.message || "提交") +
      "  " +
      (latest.entryCount || 0) +
      " 个文件  " +
      String(latest.id || "").slice(0, 8);
  }

  function renderHistory() {
    historyList.innerHTML = "";
    commits.forEach(function (commit) {
      var li = document.createElement("li");
      li.textContent =
        formatTime(commit.createdAt) +
        "  " +
        (commit.message || "提交") +
        "  " +
        (commit.entryCount || 0) +
        " 个文件  " +
        String(commit.id || "").slice(0, 8);
      historyList.appendChild(li);
    });
  }

  function render() {
    renderCrumbs();
    renderTree();
    renderList();
    document.getElementById("nav-back").disabled = trailAt <= 0;
    document.getElementById("nav-forward").disabled = trailAt >= trail.length - 1;
    document.getElementById("nav-up").disabled = !cwd || !!(queryBox.value || "").trim();
  }

  function defaultConfig(secret) {
    return (
      '{\n  "mcpServers": {\n    "twigmark": {\n      "url": "' +
      mcpUrl.value +
      '",\n      "headers": {\n        "Authorization": "Bearer ' +
      (secret || "这里粘贴令牌") +
      '"\n      }\n    }\n  }\n}'
    );
  }

  function renderTokens(tokens, fresh) {
    tokenList.innerHTML = "";
    if (!tokens.length) {
      var empty = document.createElement("li");
      empty.textContent = "还没有长期令牌。";
      tokenList.appendChild(empty);
    }
    tokens.forEach(function (item) {
      var li = document.createElement("li");
      var text = document.createElement("span");
      text.textContent =
        item.name +
        " · 创建于 " +
        formatTime(item.createdAt) +
        (item.lastUsedAt ? " · 最近使用 " + formatTime(item.lastUsedAt) : " · 还没用过");
      var revoke = actionButton("作废", function () {
        revokeToken(item.id, item.name);
      });
      li.appendChild(text);
      li.appendChild(revoke);
      tokenList.appendChild(li);
    });
    if (fresh) {
      tokenOnce.hidden = false;
      tokenOnce.innerHTML = "";
      var title = document.createElement("strong");
      title.textContent = "这枚令牌只显示这一次，请立刻复制。";
      var code = document.createElement("code");
      code.textContent = fresh;
      var copy = actionButton("复制令牌", function () {
        copyText(fresh);
      });
      tokenOnce.appendChild(title);
      tokenOnce.appendChild(code);
      tokenOnce.appendChild(copy);
      mcpConfig.textContent = defaultConfig(fresh);
    }
  }

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(
        function () {
          setStatus(workStatus, "已复制", "ok");
        },
        function () {
          setStatus(workStatus, "复制失败，请手动选择", "error");
        }
      );
      return;
    }
    setStatus(workStatus, "浏览器不允许自动复制，请手动选择", "error");
  }

  async function loadTokens() {
    var data = await api("/api/account/tokens", { headers: authHeaders() });
    renderTokens(data.tokens || []);
    if (tokenOnce.hidden) mcpConfig.textContent = defaultConfig("");
  }

  async function revokeToken(id, name) {
    if (!window.confirm("作废令牌「" + name + "」？已经配置它的客户端会立刻连不上。")) return;
    await api("/api/account/tokens/" + encodeURIComponent(id), { method: "DELETE", headers: authHeaders() });
    setStatus(workStatus, "已作废", "ok");
    await loadTokens();
  }

  async function loadSession() {
    var me = await api("/api/auth/me", { headers: authHeaders() });
    var user = me.user || {};
    who.textContent = (user.username || "") + (user.email ? "  ·  " + user.email : "");
    document.getElementById("logout").hidden = false;
    loginCard.hidden = true;
    sessionCard.hidden = false;
    mcpConfig.textContent = defaultConfig("");
    await Promise.all([loadFiles(), loadHistory(), loadTokens()]);
    if (!window.__twigmarkAccountPoll) {
      window.__twigmarkAccountPoll = window.setInterval(function () {
        if (sessionCard.hidden || !localStorage.getItem("twigmarkToken")) return;
        loadFiles().catch(function () {});
        loadHistory().catch(function () {});
      }, 5000);
    }
  }

  async function loadFiles() {
    var data = await api("/api/files", { headers: authHeaders() });
    files = data.files || [];
    render();
  }

  async function loadHistory() {
    var data = await api("/api/sync/history?limit=20", { headers: authHeaders() });
    commits = data.commits || [];
    renderHistoryLine();
    renderHistory();
  }

  async function downloadFile(path) {
    setStatus(workStatus, "正在下载 " + path, "");
    try {
      var response = await fetch("/api/files/" + encodePath(path), { headers: authHeaders() });
      if (!response.ok) throw new Error("下载失败");
      var blob = await response.blob();
      var link = document.createElement("a");
      link.href = URL.createObjectURL(blob);
      link.download = path.split("/").pop() || "download";
      link.click();
      URL.revokeObjectURL(link.href);
      setStatus(workStatus, "已开始下载", "ok");
    } catch (error) {
      setStatus(workStatus, error.message || "下载失败", "error");
    }
  }

  async function deleteFile(path) {
    if (!window.confirm("从服务器去掉这个文件？\n" + path + "\n桌面端下次拉取时，本机对应文件也会被去掉。")) return;
    setStatus(workStatus, "正在删除…", "");
    try {
      await api("/api/account/file/" + encodePath(path), { method: "DELETE", headers: authHeaders() });
      setStatus(workStatus, "已删除，并写入一条同步记录", "ok");
      await Promise.all([loadFiles(), loadHistory()]);
    } catch (error) {
      setStatus(workStatus, error.message || "删除失败", "error");
    }
  }

  async function uploadFile(file) {
    var rel = cwd ? cwd + "/" + file.name : file.name;
    setStatus(workStatus, "正在上传 " + rel, "");
    try {
      var bytes = await file.arrayBuffer();
      await api("/api/account/file/" + encodePath(rel), {
        method: "PUT",
        headers: authHeaders({ "Content-Type": "application/octet-stream" }),
        body: bytes,
      });
      setStatus(workStatus, "已上传到当前文件夹，并写入一条同步记录", "ok");
      await Promise.all([loadFiles(), loadHistory()]);
    } catch (error) {
      setStatus(workStatus, error.message || "上传失败", "error");
    }
  }

  document.getElementById("login-form").addEventListener("submit", async function (event) {
    event.preventDefault();
    setStatus(loginStatus, "正在登录…", "");
    try {
      var response = await fetch("/api/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          username: document.getElementById("login-user").value.trim(),
          password: document.getElementById("login-password").value,
        }),
      });
      var body = await response.json();
      if (!response.ok) throw new Error(body.message || "登录失败");
      token = body.token;
      localStorage.setItem(TOKEN_KEY, token);
      setStatus(loginStatus, "", "");
      await loadSession();
    } catch (error) {
      setStatus(loginStatus, error.message || "登录失败", "error");
    }
  });

  document.getElementById("logout").addEventListener("click", async function () {
    try {
      await fetch("/api/auth/logout", { method: "POST", headers: authHeaders() });
    } catch (error) {}
    localStorage.removeItem(TOKEN_KEY);
    token = "";
    showLogin("");
  });

  document.getElementById("reload").addEventListener("click", function () {
    Promise.all([loadFiles(), loadHistory()]).catch(function (error) {
      setStatus(workStatus, error.message || "刷新失败", "error");
    });
  });

  document.getElementById("nav-back").addEventListener("click", function () {
    if (trailAt <= 0) return;
    trailAt -= 1;
    queryBox.value = "";
    go(trail[trailAt], false);
  });

  document.getElementById("nav-forward").addEventListener("click", function () {
    if (trailAt >= trail.length - 1) return;
    trailAt += 1;
    queryBox.value = "";
    go(trail[trailAt], false);
  });

  document.getElementById("nav-up").addEventListener("click", function () {
    if (!cwd) return;
    queryBox.value = "";
    go(parentOf(cwd), true);
  });

  queryBox.addEventListener("input", render);

  document.getElementById("upload-file").addEventListener("change", async function (event) {
    var list = event.target.files || [];
    for (var i = 0; i < list.length; i++) {
      await uploadFile(list[i]);
    }
    event.target.value = "";
  });

  document.getElementById("toggle-mcp").addEventListener("click", function () {
    mcpPane.hidden = !mcpPane.hidden;
    this.setAttribute("aria-pressed", mcpPane.hidden ? "false" : "true");
    if (!mcpPane.hidden) loadTokens().catch(function () {});
  });

  document.getElementById("token-form").addEventListener("submit", async function (event) {
    event.preventDefault();
    var name = document.getElementById("token-name").value.trim() || "MCP";
    setStatus(workStatus, "正在创建令牌…", "");
    try {
      var created = await api("/api/account/tokens", {
        method: "POST",
        headers: authHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify({ name: name }),
      });
      document.getElementById("token-name").value = "";
      var data = await api("/api/account/tokens", { headers: authHeaders() });
      renderTokens(data.tokens || [], created.token);
      setStatus(workStatus, "令牌已创建，只显示这一次", "ok");
    } catch (error) {
      setStatus(workStatus, error.message || "创建失败", "error");
    }
  });

  document.getElementById("history-toggle").addEventListener("click", function () {
    historyList.hidden = !historyList.hidden;
  });

  if (token) {
    loadSession().catch(function () {
      showLogin("无法读取账号，请重新登录");
    });
  } else {
    showLogin("");
  }
})();
