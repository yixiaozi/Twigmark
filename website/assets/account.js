(function () {
  var files = [];
  var commits = [];
  var cwd = "";
  var trail = [""];
  var trailAt = 0;
  var openFolders = { "": true };
  var account = window.TwigmarkAccount;

  var loginCard = document.getElementById("login-card");
  var sessionCard = document.getElementById("session-card");
  var workStatus = document.getElementById("work-status");
  var fileRows = document.getElementById("file-rows");
  var fileCount = document.getElementById("file-count");
  var queryBox = document.getElementById("file-query");
  var crumbs = document.getElementById("crumbs");
  var tree = document.getElementById("folder-tree");
  var fileMenu = document.getElementById("file-menu");
  var versionCard = document.getElementById("version-card");
  var versionTitle = document.getElementById("version-title");
  var versionStatus = document.getElementById("version-status");
  var versionList = document.getElementById("version-list");

  function setStatus(text, kind) {
    account.setStatus(workStatus, text, kind);
  }

  function encodePath(rel) {
    return account.encodePath(rel);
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
      timeCell.textContent = row.kind === "file" ? account.formatTime(row.updatedAt) : "";
      var sizeCell = document.createElement("td");
      sizeCell.textContent = row.kind === "folder" ? row.items + " 项" : account.formatSize(row.size);
      var actionCell = document.createElement("td");
      if (row.kind === "file") {
        actionCell.appendChild(
          actionButton("下载", function () {
            downloadFile(row.path);
          })
        );
        actionCell.appendChild(
          actionButton("删除", function () {
            deleteFile(row.path);
          })
        );
        tr.addEventListener("contextmenu", function (event) {
          event.preventDefault();
          showFileMenu(event.clientX, event.clientY, row.path);
        });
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

  function hideFileMenu() {
    fileMenu.hidden = true;
    fileMenu.innerHTML = "";
  }

  function showFileMenu(x, y, path) {
    fileMenu.innerHTML = "";
    [
      ["版本", function () { showVersions(path); }],
      ["下载", function () { downloadFile(path); }],
      ["删除", function () { deleteFile(path); }],
    ].forEach(function (item) {
      var button = document.createElement("button");
      button.type = "button";
      button.textContent = item[0];
      button.addEventListener("click", function () {
        hideFileMenu();
        item[1]();
      });
      fileMenu.appendChild(button);
    });
    fileMenu.hidden = false;
    var width = fileMenu.offsetWidth || 140;
    var height = fileMenu.offsetHeight || 110;
    fileMenu.style.left = Math.min(x, window.innerWidth - width - 8) + "px";
    fileMenu.style.top = Math.min(y, window.innerHeight - height - 8) + "px";
  }

  function renderHistoryLine() {
    var button = document.getElementById("history-toggle");
    if (!commits.length) {
      button.textContent = "还没有同步记录";
      return;
    }
    var latest = commits[0];
    button.textContent =
      account.formatTime(latest.createdAt) +
      "  " +
      (latest.message || "提交") +
      "  " +
      (latest.entryCount || 0) +
      " 个文件  " +
      String(latest.id || "").slice(0, 8);
  }

  function render() {
    renderCrumbs();
    renderTree();
    renderList();
    document.getElementById("nav-back").disabled = trailAt <= 0;
    document.getElementById("nav-forward").disabled = trailAt >= trail.length - 1;
    document.getElementById("nav-up").disabled = !cwd || !!(queryBox.value || "").trim();
  }

  async function loadFiles() {
    var data = await account.api("/api/files", { headers: account.authHeaders() });
    files = data.files || [];
    render();
  }

  async function loadHistory() {
    var data = await account.api("/api/sync/history?limit=20", { headers: account.authHeaders() });
    commits = data.commits || [];
    renderHistoryLine();
  }

  async function downloadFile(path) {
    setStatus("正在下载 " + path, "");
    try {
      var response = await fetch("/api/files/" + encodePath(path), { headers: account.authHeaders() });
      if (!response.ok) throw new Error("下载失败");
      var blob = await response.blob();
      var link = document.createElement("a");
      link.href = URL.createObjectURL(blob);
      link.download = path.split("/").pop() || "download";
      link.click();
      URL.revokeObjectURL(link.href);
      setStatus("已开始下载", "ok");
    } catch (error) {
      setStatus(error.message || "下载失败", "error");
    }
  }

  async function downloadBlob(path, hash) {
    setStatus("正在下载这一版 " + path, "");
    try {
      var response = await fetch("/api/sync/blob/" + encodeURIComponent(hash), {
        headers: account.authHeaders(),
      });
      if (!response.ok) throw new Error("下载失败");
      var blob = await response.blob();
      var link = document.createElement("a");
      link.href = URL.createObjectURL(blob);
      link.download = path.split("/").pop() || "download";
      link.click();
      URL.revokeObjectURL(link.href);
      setStatus("已开始下载这一版", "ok");
    } catch (error) {
      setStatus(error.message || "下载失败", "error");
    }
  }

  async function deleteFile(path) {
    if (!window.confirm("从服务器去掉这个文件？\n" + path + "\n桌面端下次拉取时，本机对应文件也会被去掉。")) return;
    setStatus("正在删除…", "");
    try {
      await account.api("/api/account/file/" + encodePath(path), {
        method: "DELETE",
        headers: account.authHeaders(),
      });
      setStatus("已删除，并写入一条同步记录", "ok");
      await Promise.all([loadFiles(), loadHistory()]);
    } catch (error) {
      setStatus(error.message || "删除失败", "error");
    }
  }

  async function restoreVersion(path, commitId) {
    if (!window.confirm("把 " + path + " 恢复到这一版？恢复后会写入一条新的同步记录。")) return;
    account.setStatus(versionStatus, "正在恢复…", "");
    try {
      await account.api("/api/sync/restore", {
        method: "POST",
        headers: account.authHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify({ path: path, commitId: commitId }),
      });
      account.setStatus(versionStatus, "已恢复，并写入一条同步记录", "ok");
      setStatus("已恢复 " + path, "ok");
      await Promise.all([loadFiles(), loadHistory(), showVersions(path)]);
    } catch (error) {
      account.setStatus(versionStatus, error.message || "恢复失败", "error");
    }
  }

  async function showVersions(path) {
    versionCard.hidden = false;
    versionTitle.textContent = path;
    versionList.innerHTML = "";
    account.setStatus(versionStatus, "正在读取版本…", "");
    try {
      var data = await account.api(
        "/api/sync/file-versions?path=" + encodeURIComponent(path) + "&limit=40",
        { headers: account.authHeaders() }
      );
      var versions = data.versions || [];
      if (!versions.length) {
        account.setStatus(versionStatus, "还没有这个文件的版本记录", "");
        return;
      }
      versions.forEach(function (item) {
        var li = document.createElement("li");
        var text = document.createElement("div");
        var message = String(item.message || "提交").replace(/\s+/g, " ").trim() || "提交";
        if (message.length > 42) message = message.slice(0, 42) + "…";
        text.textContent =
          account.formatTime(item.createdAt) +
          "  " +
          message +
          "  " +
          (item.present ? account.formatSize(item.size) : "这一版已删除") +
          "  " +
          String(item.commitId || "").slice(0, 8);
        var actions = document.createElement("div");
        if (item.present && item.blobHash) {
          actions.appendChild(
            actionButton("下载", function () {
              downloadBlob(path, item.blobHash);
            })
          );
          actions.appendChild(
            actionButton("恢复", function () {
              restoreVersion(path, item.commitId);
            })
          );
        }
        li.appendChild(text);
        li.appendChild(actions);
        versionList.appendChild(li);
      });
      account.setStatus(versionStatus, versions.length + " 个版本", "ok");
    } catch (error) {
      account.setStatus(versionStatus, error.message || "读取版本失败", "error");
    }
  }

  async function uploadFile(file) {
    var rel = cwd ? cwd + "/" + file.name : file.name;
    setStatus("正在上传 " + rel, "");
    try {
      var bytes = await file.arrayBuffer();
      await account.api("/api/account/file/" + encodePath(rel), {
        method: "PUT",
        headers: account.authHeaders({ "Content-Type": "application/octet-stream" }),
        body: bytes,
      });
      setStatus("已上传到当前文件夹，并写入一条同步记录", "ok");
      await Promise.all([loadFiles(), loadHistory()]);
    } catch (error) {
      setStatus(error.message || "上传失败", "error");
    }
  }

  account.bindSession({
    onReady: async function () {
      await Promise.all([loadFiles(), loadHistory()]);
      if (!window.__twigmarkAccountPoll) {
        window.__twigmarkAccountPoll = window.setInterval(function () {
          if (sessionCard.hidden || !account.token()) return;
          loadFiles().catch(function () {});
          loadHistory().catch(function () {});
        }, 5000);
      }
    },
  });

  document.getElementById("reload").addEventListener("click", function () {
    Promise.all([loadFiles(), loadHistory()]).catch(function (error) {
      setStatus(error.message || "刷新失败", "error");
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

  document.getElementById("version-close").addEventListener("click", function () {
    versionCard.hidden = true;
  });

  document.addEventListener("click", hideFileMenu);
  document.addEventListener("scroll", hideFileMenu, true);
  window.addEventListener("resize", hideFileMenu);
})();
