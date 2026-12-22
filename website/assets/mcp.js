(function () {
  var account = window.TwigmarkAccount;
  var status = document.getElementById("work-status");
  var mcpUrl = document.getElementById("mcp-url");
  var mcpConfig = document.getElementById("mcp-config");
  var tokenOnce = document.getElementById("token-once");
  var tokenList = document.getElementById("token-list");
  var auditStatus = document.getElementById("audit-status");
  var traceList = document.getElementById("trace-list");
  var auditDetail = document.getElementById("audit-detail");
  var selectedTrace = "";
  var rpcId = 1;

  mcpUrl.value = location.origin + "/mcp";
  mcpConfig.textContent = defaultConfig("");

  function defaultConfig(secret) {
    return (
      '{\n  "mcpServers": {\n    "twigmark": {\n      "url": "' +
      mcpUrl.value +
      '",\n      "headers": {\n        "Authorization": "Bearer ' +
      (secret || "这里粘贴令牌") +
      '"\n      }\n    }\n  }\n}'
    );
  }

  function actionButton(label, onClick) {
    var button = document.createElement("button");
    button.type = "button";
    button.className = "btn btn-tiny";
    button.textContent = label;
    button.addEventListener("click", onClick);
    return button;
  }

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(
        function () {
          account.setStatus(status, "已复制", "ok");
        },
        function () {
          account.setStatus(status, "复制失败，请手动选择", "error");
        }
      );
      return;
    }
    account.setStatus(status, "浏览器不允许自动复制，请手动选择", "error");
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
        account.formatTime(item.createdAt) +
        (item.lastUsedAt ? " · 最近使用 " + account.formatTime(item.lastUsedAt) : " · 还没用过");
      li.appendChild(text);
      li.appendChild(
        actionButton("作废", function () {
          revokeToken(item.id, item.name);
        })
      );
      tokenList.appendChild(li);
    });
    if (fresh) {
      tokenOnce.hidden = false;
      tokenOnce.innerHTML = "";
      var title = document.createElement("strong");
      title.textContent = "这枚令牌只显示这一次，请立刻复制。";
      var code = document.createElement("code");
      code.textContent = fresh;
      tokenOnce.appendChild(title);
      tokenOnce.appendChild(code);
      tokenOnce.appendChild(
        actionButton("复制令牌", function () {
          copyText(fresh);
        })
      );
      mcpConfig.textContent = defaultConfig(fresh);
    }
  }

  async function loadTokens() {
    var data = await account.api("/api/account/tokens", { headers: account.authHeaders() });
    renderTokens(data.tokens || []);
    if (tokenOnce.hidden) mcpConfig.textContent = defaultConfig("");
  }

  async function revokeToken(id, name) {
    if (!window.confirm("作废令牌「" + name + "」？已经配置它的客户端会立刻连不上。")) return;
    await account.api("/api/account/tokens/" + encodeURIComponent(id), {
      method: "DELETE",
      headers: account.authHeaders(),
    });
    account.setStatus(status, "已作废", "ok");
    await loadTokens();
  }

  function auditArgs(extra) {
    var args = extra || {};
    args._audit = {
      caller: "twigmark-web",
      traceId: "web-audit-" + Date.now(),
      questionSummary: "在网站上查看 MCP 审计",
      operationGoal: "查询本账号资料库的审计记录",
    };
    return args;
  }

  async function callTool(name, args) {
    var response = await fetch("/mcp", {
      method: "POST",
      headers: account.authHeaders({ "Content-Type": "application/json" }),
      body: JSON.stringify({
        jsonrpc: "2.0",
        id: rpcId++,
        method: "tools/call",
        params: { name: name, arguments: args },
      }),
    });
    var body = await response.json();
    if (!response.ok) throw new Error((body && body.message) || "审计查询失败");
    if (body.error) throw new Error(body.error.message || "审计查询失败");
    var text = "";
    var content = body.result && body.result.content;
    if (content && content[0] && content[0].text) text = content[0].text;
    else if (typeof body.result === "string") text = body.result;
    else text = JSON.stringify(body.result || {}, null, 2);
    try {
      return JSON.parse(text);
    } catch (error) {
      return { raw: text };
    }
  }

  function renderTraces(traces) {
    traceList.innerHTML = "";
    if (!traces.length) {
      var empty = document.createElement("li");
      empty.textContent = "没有匹配的审计记录";
      traceList.appendChild(empty);
      return;
    }
    traces.forEach(function (trace) {
      var li = document.createElement("li");
      var button = document.createElement("button");
      button.type = "button";
      button.className = trace.traceId === selectedTrace ? "is-active" : "";
      button.textContent =
        account.formatTime(trace.lastTs || trace.firstTs) +
        "  " +
        (trace.questionSummary || "未写问题") +
        "  " +
        (trace.callCount || 0) +
        " 次";
      button.addEventListener("click", function () {
        openTrace(trace.traceId);
      });
      li.appendChild(button);
      traceList.appendChild(li);
    });
  }

  async function openTrace(traceId) {
    selectedTrace = traceId;
    auditDetail.textContent = "正在读取明细…";
    try {
      var data = await callTool("list_audit_log", auditArgs({ limit: 80, traceId: traceId }));
      var entries = data.entries || [];
      if (!entries.length) {
        auditDetail.textContent = data.raw || "这一次没有明细";
        return;
      }
      auditDetail.textContent = entries
        .map(function (item) {
          return [
            account.formatTime(item.ts),
            item.action || item.kind || "",
            item.success === false || item.success === 0 ? "失败" : "成功",
            item.operationGoal || "",
            item.errorMessage || "",
          ]
            .filter(Boolean)
            .join("  ");
        })
        .join("\n");
      var traces = await callTool(
        "list_audit_traces",
        auditArgs({
          limit: 40,
          questionQuery: document.getElementById("audit-query").value.trim(),
        })
      );
      renderTraces(traces.traces || []);
    } catch (error) {
      auditDetail.textContent = error.message || "读取明细失败";
    }
  }

  async function searchAudit() {
    account.setStatus(auditStatus, "正在查询…", "");
    selectedTrace = "";
    auditDetail.textContent = "选择左侧的一次调用";
    try {
      var query = document.getElementById("audit-query").value.trim();
      var data = await callTool("list_audit_traces", auditArgs({ limit: 40, questionQuery: query }));
      var traces = data.traces || [];
      renderTraces(traces);
      account.setStatus(auditStatus, traces.length + " 条记录", "ok");
    } catch (error) {
      account.setStatus(auditStatus, error.message || "查询失败", "error");
    }
  }

  account.bindSession({
    onReady: async function () {
      await loadTokens();
      await searchAudit();
    },
  });

  document.getElementById("token-form").addEventListener("submit", async function (event) {
    event.preventDefault();
    var name = document.getElementById("token-name").value.trim() || "MCP";
    account.setStatus(status, "正在创建令牌…", "");
    try {
      var created = await account.api("/api/account/tokens", {
        method: "POST",
        headers: account.authHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify({ name: name }),
      });
      document.getElementById("token-name").value = "";
      var data = await account.api("/api/account/tokens", { headers: account.authHeaders() });
      renderTokens(data.tokens || [], created.token);
      account.setStatus(status, "令牌已创建，只显示这一次", "ok");
    } catch (error) {
      account.setStatus(status, error.message || "创建失败", "error");
    }
  });

  document.getElementById("audit-form").addEventListener("submit", function (event) {
    event.preventDefault();
    searchAudit();
  });
})();
