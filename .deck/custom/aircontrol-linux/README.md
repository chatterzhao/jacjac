# AirControl Linux Server服务端验证环境

在 Linux 容器里跑 AirControl **daemon**（Server服务端），用于验证
`docs/roadmap.md` Phase 0 的跨端项：「另拿一台 Linux 测试机（或 Docker 容器）
验证纯终端连通性，确保架构不为单机绑死」。

## 与官方 ubuntu 模板的差异

| 项 | 官方 `ubuntu` | 本模板 `aircontrol-linux` |
|---|---|---|
| 依赖 | git/curl/wget/ssh/build-essential | 加上 **tmux**（daemon 会话管理）+ **openjdk-17-jre-headless**（daemon 运行时） |
| 端口 | 无 | `DAEMON_PORT`（默认 18080）发布到宿主机 |
| 容器名 | `ubuntu2204` | `aircontrol-linux` |

## 使用

```bash
# 在项目根目录执行
deck start aircontrol

# 进入容器
deck shell aircontrol-linux

# 容器内启动 daemon（项目根已挂到 /workspace）
/workspace/daemon/build/install/daemon/bin/daemon \
  --ws-port 18080 --pin 1234 --session aircontrol-linux

# 宿主机（macOS）侧跑冒烟Client客户端
./client/build/install/client/bin/client \
  --host 127.0.0.1 --port 18080 --pin 1234 --prompt 'echo hello'
```

无头容器里 `java.awt.Robot` 不可用，截图请求会按架构约定降级为
`E_SCREENSHOT`（见 `docs/architecture.md` 第 3 节屏幕捕获矩阵），
终端回显链路不受影响。

## 前置条件

- `docker.io` 在国内被 TLS 劫持，`.env` 里 `DOCKER_REGISTRY` 必须指向镜像站
  （默认 `docker.1ms.run`）。
- 项目根目录需先 `./gradlew :daemon:installDist` 产出可运行发行版。
