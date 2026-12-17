    (function() {
        var userMenu = document.getElementById('userHeaderMenu');
        var userBtn = document.getElementById('userHeaderBtn');
        var securityBtn = document.getElementById('securityHeaderBtn');
        var userAvatar = document.getElementById('userHeaderAvatar');
        var userDisplayName = document.getElementById('userHeaderDisplayName');
        var userUsername = document.getElementById('userHeaderUsername');
        var adminBtn = document.getElementById('adminHeaderBtn');
        var logoutBtn = document.getElementById('userLogoutBtn');
        var authenticated = false;
        
        function checkUserAuth() {
            fetch('/web/user/me')
                .then(function(r) { return r.json(); })
                .then(function(resp) {
                    if (resp.code === 200 && resp.data) {
                        var data = resp.data;
                        // 管理员也可以正常使用工作台；管理台仅通过显式入口进入。
                        // 已登录时显示用户菜单，未登录时保留安全入口，便于登录或初始化管理员。
                        authenticated = data.authEnabled && data.authenticated;
                        if (userMenu) {
                            userMenu.style.display = authenticated ? 'block' : 'none';
                        }
                        if (userBtn) {
                            userBtn.style.display = authenticated ? 'flex' : 'none';
                        }
                        if (securityBtn) {
                            securityBtn.style.display = authenticated ? 'none' : 'flex';
                        }
                        if (adminBtn) {
                            adminBtn.style.display = (authenticated && data.role === 'admin') ? 'flex' : 'none';
                        }
                        if (authenticated) {
                            var displayName = data.displayName || data.username || '';
                            var username = data.username || '';
                            if (userDisplayName) userDisplayName.textContent = displayName;
                            if (userUsername) userUsername.textContent = username ? '@' + username : '';
                            if (userAvatar) userAvatar.textContent = displayName ? displayName.charAt(0).toUpperCase() : 'U';
                            userBtn.title = window.I18n ? window.I18n.t('header.user') : '用户';
                        }
                    }
                })
                .catch(function() {});
        }
        
        // 用户按钮统一承载管理入口和退出登录；未登录时显示独立的安全入口。
        userBtn.addEventListener('click', function() {
            if (!authenticated) return;
            var open = userMenu.classList.toggle('open');
            userBtn.setAttribute('aria-expanded', open ? 'true' : 'false');
        });
        logoutBtn.addEventListener('click', function() {
            var doLogout = function() {
                fetch('/web/logout', { method: 'POST', credentials: 'same-origin' })
                    .then(function() { window.location.reload(); });
            };
            var confirmText = I18n.t('common.logoutConfirm');
            layer.confirm(confirmText, {
                title: I18n.t('common.confirm'),
                btn: [I18n.t('common.logout'), I18n.t('common.cancel')],
                icon: 3,
                offset: '120px'
            }, function(index) {
                layer.close(index);
                doLogout();
            });
        });
        document.addEventListener('click', function(event) {
            if (!userMenu.contains(event.target)) {
                userMenu.classList.remove('open');
                userBtn.setAttribute('aria-expanded', 'false');
            }
        });
        userMenu.addEventListener('keydown', function(event) {
            if (event.key === 'Escape') {
                userMenu.classList.remove('open');
                userBtn.setAttribute('aria-expanded', 'false');
                userBtn.focus();
            }
        });
        
        // 页面加载完成后检查
        if (document.readyState === 'complete') {
            checkUserAuth();
        } else {
            document.addEventListener('DOMContentLoaded', checkUserAuth);
        }
        
        // 定期检查（每5分钟）
        setInterval(checkUserAuth, 5 * 60 * 1000);
    })();
    
