#!/usr/bin/env bash
#
# 网络：**默认照系统走，连不上才去掉代理**（用户定的规矩 ✓，一处维护 ✓）
#
#   默认走系统的网络 —— 它是代理就代理，它不是就不是。
#   但是遇到网络问题，先去掉代理。还是不通就提示网络不通。
#
# ## 为什么要抽成一处
#
# 这条规矩原来是**内联在 `publish-public.sh` 里**的 ✗ —— 于是 `release.sh` 自己收尾的
# 那些 `gh` 调用**没被覆盖** ✗✓：实测发布本体全对（GitHub 7/7、Gitee 9/7 ✓），
# 之后一个 `gh` 调用却撞了 `net/http: TLS handshake timeout` ✗，整轮退出码变 1 ✓。
# 现在两边都 `source` 这一份 ✓。
#
# ## 为什么需要"探测"而不是直接不用代理
#
# 实测（2026-09-23）：这台机器系统里配了代理 `127.0.0.1:7890`，而那个代理**转发是坏的**
#（TCP 收下、不往外送 ✗）→ `gh`/`git push`/`curl` 全"超时" ✓；而**同一时刻直连是好的**
#（`api.github.com` 0.48 秒 200 ✓）。
#
# ⚠️ 但**不能一律不用代理** ✗：有的环境（公司网络）**必须**走代理才出得去 ✓ ——
# 那就该照系统设置走 ✓。所以顺序是：**先按系统来** ✓ → 不通、且去掉代理能通 → 才摘掉 ✓。

# 调用它即可；重复调用无害（代理已经摘掉时直接返回 ✓）。
aircontrol_network_probe() {
    # 显式关掉探测的逃生舱（测试/离线环境用 ✓）
    if [ "${AIRCONTROL_NO_PROXY_PROBE:-0}" = "1" ]; then return 0; fi
    # 系统压根没配代理 → 没什么可切的 ✓
    if [ -z "${http_proxy:-}${https_proxy:-}${HTTP_PROXY:-}${HTTPS_PROXY:-}${all_proxy:-}${ALL_PROXY:-}" ]; then
        return 0
    fi
    # 按系统设置试一下 GitHub ✓（6 秒够分辨"超时"与"慢" ✓）
    if curl -s -o /dev/null --max-time 6 https://api.github.com/ 2>/dev/null; then
        return 0
    fi
    if env -u http_proxy -u https_proxy -u all_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY \
            curl -s -o /dev/null --max-time 8 https://api.github.com/ 2>/dev/null; then
        echo "⚠️  系统网络（走代理）连不上 GitHub —— **去掉代理直连是通的**，本次改用直连 ✓"
        echo "    （这就是「遇到网络问题先去掉代理」那条规矩；代理没坏就不会走到这里 ✓）"
        unset http_proxy https_proxy all_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY
    else
        echo "⚠️  系统网络连不上 GitHub，去掉代理也不行 —— 会把失败如实报出来 ✓"
    fi
}
