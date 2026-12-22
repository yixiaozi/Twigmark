(function (global) {
  var TOKEN_KEY = "twigmarkToken";

  function token() {
    return localStorage.getItem(TOKEN_KEY) || "";
  }

  function setToken(value) {
    if (value) localStorage.setItem(TOKEN_KEY, value);
    else localStorage.removeItem(TOKEN_KEY);
  }

  function authHeaders(extra) {
    var headers = extra || {};
    headers.Authorization = "Bearer " + token();
    return headers;
  }

  function setStatus(node, text, kind) {
    if (!node) return;
    node.textContent = text || "";
    node.classList.toggle("is-ok", kind === "ok");
    node.classList.toggle("is-error", kind === "error");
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
    var ss = String(date.getSeconds()).padStart(2, "0");
    return y + "-" + m + "-" + d + " " + hh + ":" + mm + ":" + ss;
  }

  function encodePath(rel) {
    return String(rel)
      .split("/")
      .map(function (part) {
        return encodeURIComponent(part);
      })
      .join("/");
  }

  async function api(path, options) {
    var response = await fetch(path, options);
    var type = response.headers.get("content-type") || "";
    var body = type.indexOf("application/json") >= 0 ? await response.json() : await response.arrayBuffer();
    if (response.status === 401) {
      setToken("");
      throw new Error("unauthorized");
    }
    if (!response.ok) {
      var message = body && body.message ? body.message : "请求失败 (" + response.status + ")";
      throw new Error(message);
    }
    return body;
  }

  async function me() {
    return api("/api/auth/me", { headers: authHeaders() });
  }

  async function login(username, password) {
    var response = await fetch("/api/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: username, password: password }),
    });
    var body = await response.json();
    if (!response.ok) throw new Error(body.message || "登录失败");
    setToken(body.token);
    return body;
  }

  async function logout() {
    try {
      await fetch("/api/auth/logout", { method: "POST", headers: authHeaders() });
    } catch (error) {}
    setToken("");
  }

  function bindSession(options) {
    var loginCard = document.getElementById("login-card");
    var sessionCard = document.getElementById("session-card");
    var loginStatus = document.getElementById("login-status");
    var who = document.getElementById("who");
    var nav = document.getElementById("account-nav");
    var logoutButton = document.getElementById("logout");

    function showLogin(message) {
      loginCard.hidden = false;
      sessionCard.hidden = true;
      logoutButton.hidden = true;
      if (nav) nav.hidden = true;
      who.textContent = "";
      setStatus(loginStatus, message || "", message ? "error" : "");
    }

    async function showSession() {
      var data = await me();
      var user = data.user || {};
      who.textContent = (user.username || "") + (user.email ? "  ·  " + user.email : "");
      loginCard.hidden = true;
      sessionCard.hidden = false;
      logoutButton.hidden = false;
      if (nav) nav.hidden = false;
      if (options.onReady) await options.onReady(user);
    }

    document.getElementById("login-form").addEventListener("submit", async function (event) {
      event.preventDefault();
      setStatus(loginStatus, "正在登录…", "");
      try {
        await login(
          document.getElementById("login-user").value.trim(),
          document.getElementById("login-password").value
        );
        setStatus(loginStatus, "", "");
        await showSession();
      } catch (error) {
        showLogin(error.message || "登录失败");
      }
    });

    logoutButton.addEventListener("click", async function () {
      await logout();
      showLogin("");
    });

    if (token()) {
      showSession().catch(function () {
        showLogin("无法读取账号，请重新登录");
      });
    } else {
      showLogin("");
    }

    return { showLogin: showLogin, showSession: showSession };
  }

  global.TwigmarkAccount = {
    token: token,
    setToken: setToken,
    authHeaders: authHeaders,
    api: api,
    login: login,
    logout: logout,
    me: me,
    setStatus: setStatus,
    formatSize: formatSize,
    formatTime: formatTime,
    encodePath: encodePath,
    bindSession: bindSession,
  };
})(window);
