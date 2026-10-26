package dev.aircontrol.app.client

// ⚠️ **从 `DeviceSession.kt` 的 `DeviceSession` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`DeviceSession.xxx()` 照样调 ✓）。

import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.session.SessionState


    internal fun DeviceSession.changed() {
    onChanged?.invoke()
}


    internal fun DeviceSession.fileDownload(path: String) {
    if (path.isBlank()) return
    val normalizedPath = dev.aircontrol.app.files.normalizeFilePathInput(path)
    val plan = dev.aircontrol.app.files.DownloadResume.plan(
        normalizedPath,
        dev.aircontrol.app.files.DownloadResume.State(dlPath, dlChunks, dlInterrupted),
    )
    dlResuming = plan.resuming
    // ★ App 被杀掉之后再进来 ✓：内存是空的 ✗，但磁盘上可能还留着半截 ✓ ——
    // 先把它读回来当"已有进度" ✓，再按同一套规矩决定从第几块接着要 ✓。
    if (downloadBuffer == null && !plan.resuming) {
        val key = path.substringAfterLast('/').substringAfterLast('\\')
        val persisted = dev.aircontrol.app.files.PartialStore.loadMeta(key)
        if (dev.aircontrol.app.files.PartialDownload.canResumeFrom(persisted, path)) {
            val restored = dev.aircontrol.app.files.PartialStore.read(key)
            if (restored != null && restored.isNotEmpty() && persisted != null) {
                downloadBuffer = dev.aircontrol.app.files.ByteAccumulator().also { it.write(restored) }
                dlChunks = persisted.chunks
                dlBytes = restored.size.toLong()
                dlPath = path
                dlInterrupted = true
            }
        }
    }
    // ⚠️ **这里原来还有一份 `if (!plan.keepPartial) { …清空… }`** ✗✓（2026-09-24 删掉）：
    // 它排在"从磁盘读回进度"**之后** ✓ —— 于是刚恢复的半截被**立刻清掉** ✗✗，
    // `fromChunk` 永远算出 0 ✓，而磁盘上那个 `.part` **还留着旧前缀** ✗ →
    // 下一次真续传就会把新内容接在旧内容后面 ✓ = **坏文件且不报错** ✗✗。
    // （设备实测：第二次下载Server服务端打的是"下载："而不是"下载续传：" ✓，App 落盘从
    //   `共 7864320` 接着涨 ✓ —— 两边的证据一起指向这里 ✓。）
    // 清不清空**只由下面 `plan2` 决定** ✓，别在这儿再清一次 ✓。
    //
    // ⚠️ 上一步可能刚从磁盘读回了进度 ✓ —— 那 plan 就得**按新状态重算** ✓，
    // 不然会拿着"从头下"的计划去发请求 ✓，磁盘里那半截白读了 ✗。
    val plan2 = dev.aircontrol.app.files.DownloadResume.plan(
        path,
        dev.aircontrol.app.files.DownloadResume.State(dlPath, dlChunks, dlInterrupted),
    )
    dlResuming = plan2.resuming
    if (!plan2.keepPartial) {
        downloadBuffer = null
        dlChunks = 0
        dlBytes = 0
        // ★ **磁盘上的半截也要清** ✗✓（2026-09-24 补）：内存清了、`.part` 留着的话 ✓，
        // 那个文件里是**上一次**的内容 ✓ —— 下次要是又判定"能续传" ✗，
        // 拼出来的就是**旧前缀 + 新数据** ✓ = 坏文件且不报错 ✗✗。
        dev.aircontrol.app.files.PartialStore.clear(path.substringAfterLast('/').substringAfterLast('\\'))
    }
    dlPath = path
    dlInterrupted = false
    val planFinal = plan2
    downloadNote = if (planFinal.resuming) {
        dev.aircontrol.app.files.DownloadResume.resumingNote(planFinal.fromChunk, dlBytes)
    } else {
        "正在下载…"
    }
    changed()
    session.fileDownload(normalizedPath, planFinal.fromChunk)
}


    internal fun DeviceSession.fileRead(path: String) {
    // ⚠️⚠️ **读【之前，把上一次【"**列目录 ✗"✗ 【的结果【清掉】✗✓**（2026-09-28 加 ✓ ÷ 见 §338 ✗）——
    //   **为什么**：两个【东西【抢【面板【里【同【一【块【地方（**列表【在上 ÷ 内容【在下 ✓**）⇒
    //   **先【列了【一个【大【目录（**实测 `docs ✗` 有 36 ✗ 项 ✓**）⇒ 【再【读【文件 ⇒
    //   **内容【落【在【旧【列表【下面 ⇒ **用户【看【不【到 ✗**（**实测【撞到 ✓ ÷ 而【把【列表【清空【后【就【显示 ✓**）✗✗
    //   ⇒ ⭐ **规矩：**"**一个【新【动作 ÷ 【替【换【掉【上【一个【视图 ✗"✗** ✓
    //     （**而【那【是【产品【判断 ÷ 【不【是【技术【判断 ✓** —— **三个【候选【方案【里【它【最【可【预【测 ✓**）✓
    fileEntries = emptyList()
    fileListTruncated = false
    fileListNote = ""
    if (path.isBlank()) return
    fileContent = null
    fileReadError = ""
    changed()
    // ⚠️ 中文键盘会把 `.` 变成 `。`（实测：敲 README.md，服务端收到 README。md ✓）
    //   ⇒ 发出之前折回半角（见 normalizeFilePathInput ✓）
    session.fileRead(dev.aircontrol.app.files.normalizeFilePathInput(path))
}


    internal fun DeviceSession.fileSearch(query: String) {
    if (query.isEmpty()) {
        // 查询空了（用户把 `@xx` 删了）→ 本地直接清掉，不用等一个来回
        fileSearchQuery = ""
        filePaths = emptyList()
        fileNames = emptyList()
        changed()
        return
    }
    session.fileSearch(query)
}


    internal fun DeviceSession.fileWrite(path: String, text: String) {
    if (path.isBlank()) return
    fileWriteNote = "正在写回…"
    changed()
    session.fileWrite(path, text)
}


    internal fun DeviceSession.fileList(path: String) {
    fileListPath = path
    fileListNote = "正在列…"
    changed()
    session.fileList(dev.aircontrol.app.files.normalizeFilePathInput(path))
}


    internal fun DeviceSession.pickAndUpload(typedTarget: String = "") {
    uploadTargetTyped = typedTarget
    uploadNote = "选一个文件…"
    changed()
    val why = dev.aircontrol.app.files.UploadBridge.start()
    if (why != null) {
        uploadNote = why
        changed()
    }
}


    internal fun DeviceSession.nextUpload() {
    val item = uploadPending?.next()
    if (item == null) {
        uploadPending = null
        uploadSeqLabel = ""
        return
    }
    uploadSeqLabel = item.progressLabel
    uploadPicked(item.name, item.bytes)
}


    internal fun DeviceSession.uploadPicked(name: String, bytes: ByteArray) {
    val clean = dev.aircontrol.app.files.UploadNames.safeName(name)
    // 目标 = 用户在路径框里填的地方 + 文件名 ✓（留空就是工作目录根下 ✓，老行为不变 ✓）
    val target = dev.aircontrol.app.files.uploadTargetPath(uploadTargetTyped, clean)
    uploadNote = "正在上传$uploadSeqLabel → $target（${bytes.size} 字节）…"
    changed()
    // app 侧的 session 方法是"发出去就返回" ✓（协程在它内部 ✓），所以这里不用 launch ✓
    session.fileUpload(target, bytes)
}


    internal fun DeviceSession.uploadQueue(files: List<Pair<String, ByteArray>>) {
    uploadPending = dev.aircontrol.app.files.UploadQueue(files)
    nextUpload()
}


    internal fun DeviceSession.showUploadNote(text: String) {
    if (text == uploadNote) return
    uploadNote = text
    changed()
}


    internal fun DeviceSession.openAgent(command: String, forceTerminal: Boolean = false) {
    // 界面用它决定**转录视图给不给输入框**：有结构化会话当然给；
    // 没有的话，Claude 还能走"一次性问答"那条只读路（daemon 侧 ClaudeOneShotSession）。
    lastOpenedCommand = command
    session.openAgent(command, forceTerminal)
}


    internal fun DeviceSession.ping() {
    if (state != SessionState.READY) {
        status = "还没连上，心跳测不了。"
        changed()
        return
    }
    pinging = true
    lastRttMs = null
    changed()
    session.ping()
}


    internal fun DeviceSession.acpSend(text: String, images: List<AcpImage> = emptyList()) {
    val trimmed = text.trim()
    // 只有文字也没有图 = 空消息，不发（真 agent 收到空的会当成一次空提问）
    if (trimmed.isEmpty() && images.isEmpty()) return
    session.acpPrompt(trimmed, images)
}


    internal fun DeviceSession.connect(pinOverride: String? = null) {
    status = "连接中 ${device.host}:${device.port} …"
    changed()
    session.connect(device.host, device.port, pinOverride ?: device.pin)
}


    internal fun DeviceSession.clearPendingApproval() {
    pendingApproval = null
    changed()
}
