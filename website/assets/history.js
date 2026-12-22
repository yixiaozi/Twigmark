(function () {
  var account = window.TwigmarkAccount;
  var commits = [];
  var selected = "";

  function shortMessage(text, max) {
    var message = String(text || "提交").replace(/\s+/g, " ").trim() || "提交";
    if (message.length > max) message = message.slice(0, max) + "…";
    return message;
  }
  var status = document.getElementById("work-status");
  var commitList = document.getElementById("commit-list");
  var fileList = document.getElementById("change-list");
  var changeTitle = document.getElementById("change-title");

  function renderCommits() {
    commitList.innerHTML = "";
    if (!commits.length) {
      var empty = document.createElement("li");
      empty.textContent = "还没有同步记录";
      commitList.appendChild(empty);
      return;
    }
    commits.forEach(function (commit) {
      var li = document.createElement("li");
      var button = document.createElement("button");
      button.type = "button";
      button.className = commit.id === selected ? "is-active" : "";
      button.textContent =
        account.formatTime(commit.createdAt) +
        "  " +
        shortMessage(commit.message, 28) +
        "  " +
        String(commit.id || "").slice(0, 8);
      button.addEventListener("click", function () {
        openCommit(commit.id);
      });
      li.appendChild(button);
      commitList.appendChild(li);
    });
  }

  function addChange(kind, path) {
    var li = document.createElement("li");
    var button = document.createElement("button");
    button.type = "button";
    button.textContent = kind + "  " + path;
    button.disabled = true;
    li.appendChild(button);
    fileList.appendChild(li);
  }

  async function openCommit(id) {
    selected = id;
    renderCommits();
    changeTitle.textContent = "正在读取修改文件…";
    fileList.innerHTML = "";
    try {
      var data = await account.api("/api/sync/changes?commit=" + encodeURIComponent(id), {
        headers: account.authHeaders(),
      });
      var commit = data.commit || {};
      changeTitle.textContent = shortMessage(commit.message, 48) + " · " + (data.changed || 0) + " 个文件有变化";
      (data.renamed || []).forEach(function (item) {
        addChange("更名", (item.from || "") + "  →  " + (item.to || ""));
      });
      (data.added || []).forEach(function (path) {
        addChange("新增", path);
      });
      (data.modified || []).forEach(function (path) {
        addChange("修改", path);
      });
      (data.deleted || []).forEach(function (path) {
        addChange("删除", path);
      });
      if (!(data.changed || 0)) {
        var empty = document.createElement("li");
        empty.textContent = "这一次提交没有文件变化";
        fileList.appendChild(empty);
      }
    } catch (error) {
      changeTitle.textContent = error.message || "读取失败";
    }
  }

  async function loadHistory() {
    account.setStatus(status, "正在读取版本记录…", "");
    var data = await account.api("/api/sync/history?limit=80", { headers: account.authHeaders() });
    commits = data.commits || [];
    renderCommits();
    account.setStatus(status, commits.length ? commits.length + " 条记录" : "还没有同步记录", "ok");
    if (commits.length) await openCommit(commits[0].id);
    else changeTitle.textContent = "选择左侧的一次提交";
  }

  account.bindSession({
    onReady: loadHistory,
  });
})();
