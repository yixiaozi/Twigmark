(function () {
  var form = document.getElementById("register-form");
  var statusEl = document.getElementById("register-status");
  var submitBtn = document.getElementById("register-submit");
  if (!form) return;

  // Same-origin /api on production (nginx). On local static preview, hit auth :7730.
  var API_BASE = window.TWIGMARK_API_BASE;
  if (API_BASE == null || API_BASE === "") {
    var host = window.location && window.location.hostname;
    var port = window.location && window.location.port;
    if (host === "127.0.0.1" || host === "localhost") {
      if (port && port !== "7730") {
        API_BASE = window.location.protocol + "//" + host + ":7730";
      } else {
        API_BASE = "";
      }
    } else {
      API_BASE = "";
    }
  }

  function setStatus(message, isError) {
    if (!statusEl) return;
    statusEl.textContent = message || "";
    statusEl.className = "auth-status" + (isError ? " is-error" : " is-ok");
  }

  form.addEventListener("submit", function (event) {
    event.preventDefault();
    var username = (document.getElementById("username").value || "").trim();
    var email = (document.getElementById("email").value || "").trim();
    var password = document.getElementById("password").value || "";

    if (!/^[A-Za-z0-9_]{3,32}$/.test(username)) {
      setStatus("用户名需为 3–32 位字母、数字或下划线", true);
      return;
    }
    if (!email || email.indexOf("@") < 0) {
      setStatus("请填写有效邮箱", true);
      return;
    }
    if (password.length < 8) {
      setStatus("密码至少 8 位", true);
      return;
    }

    submitBtn.disabled = true;
    setStatus("正在注册…", false);

    fetch(API_BASE + "/api/auth/register", {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify({ username: username, email: email, password: password }),
    })
      .then(function (res) {
        return res.json().then(function (data) {
          return { ok: res.ok, status: res.status, data: data };
        });
      })
      .then(function (result) {
        if (!result.ok || !result.data || result.data.ok !== true) {
          var msg =
            (result.data && result.data.message) ||
            "注册失败（HTTP " + result.status + "）";
          throw new Error(msg);
        }
        setStatus("注册成功。请打开桌面端「产品设置 → 账号」登录。", false);
        form.reset();
      })
      .catch(function (err) {
        setStatus(err && err.message ? err.message : "网络错误，请稍后重试", true);
      })
      .finally(function () {
        submitBtn.disabled = false;
      });
  });
})();
