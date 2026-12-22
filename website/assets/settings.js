(function () {
  var account = window.TwigmarkAccount;
  var status = document.getElementById("work-status");

  account.bindSession({
    onReady: function (user) {
      document.getElementById("setting-username").textContent = user.username || "";
      document.getElementById("setting-email").textContent = user.email || "";
    },
  });

  document.getElementById("password-form").addEventListener("submit", async function (event) {
    event.preventDefault();
    var current = document.getElementById("current-password").value;
    var next = document.getElementById("new-password").value;
    var again = document.getElementById("new-password-again").value;
    if (next !== again) {
      account.setStatus(status, "两次输入的新密码不一致", "error");
      return;
    }
    account.setStatus(status, "正在修改密码…", "");
    try {
      await account.api("/api/account/password", {
        method: "POST",
        headers: account.authHeaders({ "Content-Type": "application/json" }),
        body: JSON.stringify({ currentPassword: current, newPassword: next }),
      });
      document.getElementById("current-password").value = "";
      document.getElementById("new-password").value = "";
      document.getElementById("new-password-again").value = "";
      account.setStatus(status, "密码已更新", "ok");
    } catch (error) {
      account.setStatus(status, error.message || "修改失败", "error");
    }
  });
})();
