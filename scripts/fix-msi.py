#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 jpackage 打出来的 msi **修成"用户拿到手不别扭"的样子** —— 两件事，都在同一个 MSI 上。

```
① 开始菜单那个文件夹别再叫「未知」   →  改成产品名 ✓
② 记住上次装在哪儿，重装默认选中它   →  补上 jpackage **没接**的那一路 ✓（见下）
```

## ① 为什么菜单名字是「未知」

jpackage 只声明 `ProductLanguage=1033`（英文）✓，而 **WiX v3 的本地化字符串在这台中文
Windows 上取不到** ✓ ⇒ MSI 的 `Directory` 表里那个 `DefaultDir` **字面就是 `未知`** ✓ ⇒
装完开始菜单里那个文件夹就叫 **`未知`** ✓：`…\\Start Menu\\Programs\\未知\\AirControl.lnk` ✓

这不是我们写的字 ✗（报告出来的 ✓）。实测「只给 `--vendor`」改不掉它 ✗ ——
那只改 `Manufacturer` ✓（那个已生效 ✓）。所以直接改 MSI 自己的表 ✓。

## ② 为什么"重装记不住安装位置"（2026-09-29 查清 ✓）

**先把事实摆出来**（用 `msi-tables.py` 读出来的原文 ✓，不是猜 ✓）：

```
RegLocator : Software\\AirControl\\AirControl\\1.82   ← ⚠️ 版本号写死在 key 里
AppSearch  : RM_RF48431AECBD69377EA800D62616352F20  ← 搜出来的属性叫这个名字
Property   : （没有 INSTALLDIR 这一行）
```

两处都坏 ✓：

* **key 里带版本号** ✗ ⇒ 装 `1.82` 时写进 `…\\1.82` ✓，而升到 `1.83` 时它去读 `…\\1.83` ✓
  —— 那个键**还不存在** ✓ ⇒ 必然读空 ✓（所以"跨版本重装记住位置"**从来没可能成功过** ✗）。
* **搜出来的东西没人用** ✗ ⇒ `AppSearch` 填的是 `RM_RF…` 这个属性 ✓，
  而 **`INSTALLDIR` 没有任何一行去赋值** ✓（`Property` 表里连 `INSTALLDIR` 都没有 ✓，
  `CustomAction` 表里也没有一条 `Type=51` 去设它 ✓）。查清了：`RM_RF…` 只喂给
  `WixRemoveFolderEx`（**升级时删掉旧目录树** ✓，见 `WixRemoveFolderEx` 表 ✓），
  和"记住安装位置"**不是一回事** ✓。

⇒ 修法是**只增不改** ✓（jpackage 自己那套 RM_RF 一律不动 ✗，免得把卸载清理弄坏 ✓）：

```
INSERT Registry   : Software\\AirControl  InstallDir = [INSTALLDIR]   （挂在原来那个组件上）
INSERT RegLocator : Signature=ACRememberInstallDir  Root=HKCU  Key=Software\\AirControl  Name=InstallDir
INSERT AppSearch  : Property=INSTALLDIR  ←  ACRememberInstallDir
```

为什么这样就对了 ✓（**顺序是关键** ✓，我核过两张序列表 ✓）：

```
InstallUISequence / InstallExecuteSequence：
   50  AppSearch             ← 先把上次的目录读进 INSTALLDIR ✓（**此时旧版本还在** ✓）
  798  RemoveExistingProducts ← 升级时到这里才删旧版本（连带删掉旧的那格注册表 ✓）
 1000  CostFinalize          ← 目录定案：INSTALLDIR 有值就用它 ✓
 5000  WriteRegistryValues   ← 把这次选的目录写回去 ✓（供下一次用 ✓）
```

⚠️ 所以 AppSearch **必须排在 RemoveExistingProducts 之前** ✓ —— 实测两张表里它都在
`Sequence=50` ✓（`InstallExecuteSequence` 里也有 ✓ ⇒ **静默装也记得住** ✓，不只是向导装 ✓）。

## ③ 两个必须知道的约束

* **改 MSI 会毁掉它的数字签名** ✗ —— 我们的 msi **本来就没签名** ✓（jpackage 不签 ✓），
  所以这条现在不成立 ✓；哪天开始签名了，这个脚本**必须挪到签名之前**跑 ✓。
* **只增不改** ✓：写操作只有一条 `UPDATE Directory` ＋ 三条 `INSERT` ✓，
  任何一张表对不上就**打一句"跳过"并退 0** ✓（**绝不因此让打包失败** ✗）——
  但**改完读回来对不上就退 1** ✓（那是我们自己的 bug ✓，不该悄悄放过 ✓）。

## ④ ctypes 调 msi.dll 的三个坑（都实测踩过 ✓，别再踩 ✓）

① **必须声明 `argtypes` / `restype`** ✗✓ —— 不声明时 ctypes 把 `HANDLE` 当 32 位 int 传 ✓，
   于是 MSI 那边拿到的句柄是坏的 ✓（实测：能开库、能查、**一读字符串就每一格都报错** ✓，
   看着像"表坏了" ✗，其实是调用约定 ✗）。
② **`MsiRecordGetStringW` 的第 4 个参数是【入参】** ✗✓ —— 它要的是"**缓冲区能装多少个字符**" ✓，
   **得自己先填上** ✓。填 0 的话 MSI 每次都回 `234 (ERROR_MORE_DATA)` ✓ ——
   实测连一个 **2 个字符**的格子（`未知` ✓）都回 234 ✓，非常误导 ✓。
③ **`print("✓…")` 会撞 GBK** ✗✓ —— MSI **已经写完并 commit 之后**才抛 `UnicodeEncodeError` ✓
   ⇒ 退出码 1 ⇒ 调用方报"没改成" ✓，**其实改成了** ✓（一句打印把结论说反了 ✗）。
   ⇒ `stdout` 钉成 UTF-8 ✓（见下 ✓）。

## 用法

    fix-msi.py <msi> [--menu-name 名字] [--report]

`--report` 只读，把"装出来用户会看到什么"打出来 ✓（有没有向导 ✓、有没有桌面图标 ✓、
图标几档 ✓、记不记得住位置 ✓）—— 打包脚本拿它当**自检** ✓。
"""
import argparse
import ctypes
import sys
from ctypes import wintypes

# 坑③：Windows 上 Python 的 stdout 默认是 GBK ⇒ 一句 `✓` 就能让脚本在**写完 MSI 之后**炸 ✓
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

msi = ctypes.WinDLL("msi.dll")

# 坑①：**必须声明**
msi.MsiOpenDatabaseW.argtypes = [wintypes.LPCWSTR, wintypes.LPCWSTR, ctypes.POINTER(wintypes.HANDLE)]
msi.MsiOpenDatabaseW.restype = wintypes.UINT
msi.MsiDatabaseOpenViewW.argtypes = [wintypes.HANDLE, wintypes.LPCWSTR, ctypes.POINTER(wintypes.HANDLE)]
msi.MsiDatabaseOpenViewW.restype = wintypes.UINT
msi.MsiViewExecute.argtypes = [wintypes.HANDLE, wintypes.HANDLE]
msi.MsiViewExecute.restype = wintypes.UINT
msi.MsiViewFetch.argtypes = [wintypes.HANDLE, ctypes.POINTER(wintypes.HANDLE)]
msi.MsiViewFetch.restype = wintypes.UINT
msi.MsiRecordGetStringW.argtypes = [wintypes.HANDLE, wintypes.UINT, wintypes.LPWSTR, ctypes.POINTER(wintypes.DWORD)]
msi.MsiRecordGetStringW.restype = wintypes.UINT
msi.MsiRecordGetFieldCount.argtypes = [wintypes.HANDLE]
msi.MsiRecordGetFieldCount.restype = wintypes.UINT
# ⚠️ `Icon`.`Data` 是**二进制流** ✗✓（2026-09-29 实测 ✓）：拿 `MsiRecordGetStringW` 去读它
#    回的是 `1804 (ERROR_INVALID_DATA)` ✓ —— 看着像"图标表是空的" ✗，其实是读法不对 ✗。
#    要读流只有这一条路 ✓（而且它的 `pcbDataBuf` 又是个**入参** ✓，和第 4 个坑同族 ✓）。
msi.MsiRecordReadStream.argtypes = [wintypes.HANDLE, wintypes.UINT, ctypes.c_char_p, ctypes.POINTER(wintypes.DWORD)]
msi.MsiRecordReadStream.restype = wintypes.UINT
msi.MsiCloseHandle.argtypes = [wintypes.HANDLE]
msi.MsiCloseHandle.restype = wintypes.UINT
msi.MsiDatabaseCommit.argtypes = [wintypes.HANDLE]
msi.MsiDatabaseCommit.restype = wintypes.UINT
msi.MsiViewClose.argtypes = [wintypes.HANDLE]
msi.MsiViewClose.restype = wintypes.UINT

MSIDBOPEN_READONLY = 0
MSIDBOPEN_TRANSACT = 1
ERROR_SUCCESS = 0
ERROR_MORE_DATA = 234
ERROR_NO_MORE_ITEMS = 259

REMEMBER_SIG = "ACRememberInstallDir"      # 我们自己那条 RegLocator 的签名 ✓
REMEMBER_ID = "acRememberInstallDir"       # 我们自己那条 Registry 行的 id ✓
REMEMBER_NAME = "InstallDir"               # 值名 ✓


class Skip(Exception):
    """表/行对不上 ⇒ 跳过这一项，**不让打包失败** ✓。"""


def _check(rc, what):
    if rc != ERROR_SUCCESS:
        raise OSError(f"{what} 失败，MSI 错误码 {rc}")


def _s(hrec, field):
    """坑②：`size` 要先填成缓冲区长度 ✓。"""
    buf = ctypes.create_unicode_buffer(4096)
    size = wintypes.DWORD(len(buf))
    rc = msi.MsiRecordGetStringW(hrec, field, buf, ctypes.byref(size))
    if rc == ERROR_MORE_DATA:
        buf = ctypes.create_unicode_buffer(size.value + 1)
        size = wintypes.DWORD(len(buf))
        rc = msi.MsiRecordGetStringW(hrec, field, buf, ctypes.byref(size))
    _check(rc, f"MsiRecordGetStringW(field={field})")
    return buf.value


def _stream_len(hrec, field):
    """读一格的**二进制流**长度 ✓（`pcbDataBuf` 同样是入参 ✓ —— 先填缓冲区大小 ✓）。"""
    buf = ctypes.create_string_buffer(64 * 1024)
    size = wintypes.DWORD(len(buf))
    rc = msi.MsiRecordReadStream(hrec, field, buf, ctypes.byref(size))
    if rc != ERROR_SUCCESS:
        return -1
    total = size.value
    # 流可能比缓冲区大 ✓ ⇒ 反复读到 0 为止 ✓（只数长度，不留内容 ✓）
    while True:
        buf2 = ctypes.create_string_buffer(64 * 1024)
        n = wintypes.DWORD(len(buf2))
        rc = msi.MsiRecordReadStream(hrec, field, buf2, ctypes.byref(n))
        if rc != ERROR_SUCCESS or n.value == 0:
            break
        total += n.value
    return total


def icon_sizes(hdb):
    """`Icon` 表里每个图标的名字与字节数 ✓（**必须走流** ✓，见上面那条注释 ✓）。"""
    hview = wintypes.HANDLE()
    _check(msi.MsiDatabaseOpenViewW(hdb, "SELECT `Name`, `Data` FROM `Icon`", ctypes.byref(hview)), "建 Icon 查询")
    out = []
    try:
        _check(msi.MsiViewExecute(hview, None), "执行 Icon 查询")
        while True:
            hrec = wintypes.HANDLE()
            rc = msi.MsiViewFetch(hview, ctypes.byref(hrec))
            if rc == ERROR_NO_MORE_ITEMS:
                break
            _check(rc, "取 Icon 记录")
            try:
                out.append((_s(hrec, 1), _stream_len(hrec, 2)))
            finally:
                msi.MsiCloseHandle(hrec)
    finally:
        msi.MsiViewClose(hview)
        msi.MsiCloseHandle(hview)
    return out


def table_names(hdb):
    """库里有哪几张表 ✓ —— **缺表要靠它判** ✓，别拿错误码猜 ✗（1615 那种码说的是"语法" ✓）。"""
    return {r[0] for r in query(hdb, "SELECT `Name` FROM `_Tables`")}


def query(hdb, sql, tolerate_missing=True):
    """跑一条 SELECT，返回 `[(列...), ...]` ✓。表不存在 ⇒ 抛 [Skip] ✓。"""
    hview = wintypes.HANDLE()
    rc = msi.MsiDatabaseOpenViewW(hdb, sql, ctypes.byref(hview))
    if rc != ERROR_SUCCESS:
        if tolerate_missing:
            raise Skip(f"建不了查询（{sql}）：MSI 错误码 {rc}")
        _check(rc, f"建查询 {sql}")
    try:
        rc = msi.MsiViewExecute(hview, None)
        if rc != ERROR_SUCCESS:
            if tolerate_missing:
                raise Skip(f"执行不了查询（{sql}）：MSI 错误码 {rc}")
            _check(rc, "执行查询")
        rows = []
        while True:
            hrec = wintypes.HANDLE()
            rc = msi.MsiViewFetch(hview, ctypes.byref(hrec))
            if rc == ERROR_NO_MORE_ITEMS:
                break
            _check(rc, "取记录")
            try:
                n = msi.MsiRecordGetFieldCount(hrec)
                # ⚠️ **一行读失败不能带走整轮** ✓：某一格回 234 时跳过这行 ✓，别静默 ✗
                try:
                    rows.append(tuple(_s(hrec, i) for i in range(1, n + 1)))
                except OSError as e:
                    print(f"   （跳过一行：{e}）", file=sys.stderr)
            finally:
                msi.MsiCloseHandle(hrec)
        return rows
    finally:
        msi.MsiViewClose(hview)
        msi.MsiCloseHandle(hview)


def execute(hdb, sql):
    hview = wintypes.HANDLE()
    _check(msi.MsiDatabaseOpenViewW(hdb, sql, ctypes.byref(hview)), f"建语句 {sql}")
    try:
        _check(msi.MsiViewExecute(hview, None), f"执行 {sql}")
    finally:
        msi.MsiViewClose(hview)
        msi.MsiCloseHandle(hview)


def prop(hdb, name, default=""):
    rows = query(hdb, f"SELECT `Value` FROM `Property` WHERE `Property` = '{name}'")
    return rows[0][0] if rows else default


# ── ① 开始菜单目录名 ──────────────────────────────────────────────────────────
def patch_menu_name(hdb, want):
    rows = query(hdb, "SELECT `Directory`, `DefaultDir` FROM `Directory`")
    target = next((d for d, dd in rows if dd == "未知"), None)
    if target is None:
        print("   · 开始菜单目录名：表里没有「未知」⇒ 这项不用改 ✓")
        return None
    execute(hdb, f"UPDATE `Directory` SET `DefaultDir` = 'AirControl|{want}' WHERE `Directory` = '{target}'")
    return target


# ── ② 记住安装位置 ────────────────────────────────────────────────────────────
def patch_remember_dir(hdb):
    """返回 `(root, 原来那个带版本号的 key)` ✓；没得改就抛 [Skip] ✓。

    **只增不改** ✓：jpackage 自己那条 `RM_RF…` 一行都不碰 ✗（它管的是卸载/升级时清理旧目录树 ✓）。
    """
    app = query(hdb, "SELECT `Property`, `Signature_` FROM `AppSearch`")
    rm = next(((p, sg) for p, sg in app if p.startswith("RM_RF")), None)
    if rm is None:
        raise Skip("`AppSearch` 里找不到 jpackage 那条 RM_RF ⇒ 认不出结构")

    loc = query(hdb, f"SELECT `Key` FROM `RegLocator` WHERE `Signature_` = '{rm[1]}'")
    if not loc:
        raise Skip(f"`RegLocator` 里没有签名 {rm[1]} ⇒ 认不出结构")
    old_key = loc[0][0]

    reg = query(hdb, f"SELECT `Component_` FROM `Registry` WHERE `Name` = '{rm[0]}' AND `Value` = '[INSTALLDIR]'")
    if not reg:
        raise Skip("`Registry` 里找不到「把 [INSTALLDIR] 写进注册表」那一行")
    component = reg[0][0]

    # 稳定 key = **厂商那一层** ✓（`Software\AirControl` ✓）—— 刻意**不放进 jpackage 的
    # 版本子键里** ✗：那是它的地盘 ✓（按版本分子键 ✓），而我们这一格要**跨版本活着** ✓。
    manufacturer = prop(hdb, "Manufacturer", "AirControl") or "AirControl"
    root = f"Software\\{manufacturer}"

    execute(hdb, "INSERT INTO `Registry` (`Registry`, `Root`, `Key`, `Name`, `Value`, `Component_`) "
                 f"VALUES ('{REMEMBER_ID}', 1, '{root}', '{REMEMBER_NAME}', '[INSTALLDIR]', '{component}')")
    execute(hdb, "INSERT INTO `RegLocator` (`Signature_`, `Root`, `Key`, `Name`, `Type`) "
                 f"VALUES ('{REMEMBER_SIG}', 1, '{root}', '{REMEMBER_NAME}', 18)")
    execute(hdb, "INSERT INTO `AppSearch` (`Property`, `Signature_`) "
                 f"VALUES ('INSTALLDIR', '{REMEMBER_SIG}')")
    return root, old_key


# ── ③ 卸载时别递归强删整棵安装目录 ────────────────────────────────────────────
def patch_uninstall_safety(hdb):
    """★ 把 jpackage 那条"**卸载时递归强删整个安装目录**"去掉 ✓✓（2026-09-29 加 ✓）。

    ## 它是什么、为什么会伤人（我自己踩的 ✓）

    jpackage 的 msi 里有一张 `WixRemoveFolderEx` 表 ✓（`On=2` = 卸载时 ✓），
    它照着注册表里记的那个路径（就是上面那条 `RM_RF…` ✓）**把整个目录树递归删掉** ✗ ——
    **不管那目录里还有没有别的东西** ✓。

    实测（2026-09-29 ✓）：我把应用装进 `D:\\aircontroltest`（我的临时目录 ✓，里面还有脚本和日志 ✓），
    执行卸载 ⇒ **整个目录被清空** ✓✓（探测脚本、日志、测试用的 msi 一起没了 ✓）。

    ## 为什么去掉它是对的（**收益几乎为零，代价却是删用户的文件** ✓）

    * 它的本意是"升级时把旧目录清干净" ✓ —— 但**旧版本自己的卸载本来就会删掉它装的那些文件** ✓
      （398 行 `RemoveFile` ✓，一个个都记着 ✓）；
    * 而执行端**自己写的东西不在安装目录里** ✗✓：状态全在 `~/.aircontrol` ✓（连接码 / 设备表 /
      日志 / tmux 配置 ✓）⇒ **安装目录里不会长出"没人认领的文件"** ✓；
    * 去掉它之后退回**标准 MSI 语义** ✓：只删自己装的文件 ✓ ＋ 只删**空**目录 ✓
      （jpackage 自己的 `RemoveFolder On="uninstall"` 本来就是"空了才删" ✓）。

    ⇒ 唯一代价是"万一某个版本留下过没人认领的文件，它会留在那儿" ✓ —— 那比**误删用户的东西**轻得多 ✓。

    ⚠️ **只删那张表里的行** ✓，**不动** `CustomAction` / `InstallExecuteSequence` ✓：
    那个 deferred action（`WixRemoveFoldersEx`）在表为空时就是**空转** ✓
    —— 少改一处就少一个能弄坏安装的点 ✓。
    """
    rows = query(hdb, "SELECT `WixRemoveFolderEx`, `Property` FROM `WixRemoveFolderEx`")
    targets = [r[0] for r in rows if r[1].startswith("RM_RF")]
    if not targets:
        return None
    for t in targets:
        execute(hdb, f"DELETE FROM `WixRemoveFolderEx` WHERE `WixRemoveFolderEx` = '{t}'")
    return targets


# ── ④ 报"装出来用户会看到什么" ────────────────────────────────────────────────
def report(hdb):
    """把用户会看到的东西逐条报出来 ✓ —— 打包脚本拿它当自检 ✓（别靠"我以为配了" ✗）。"""
    print("==> 这份 msi 装出来会是什么样")
    tables = table_names(hdb)

    # ⚠️ **缺表要用 `_Tables` 判** ✓（2026-09-29 实测 ✓）：直接 `SELECT * FROM Dialog` 在缺表时
    #    回的是 `1615`（**语法**错 ✓）—— 那个码会误导人以为"查询写错了" ✗，
    #    而真相是"**这张表根本不存在**" ✓（= 没有向导 ✓）。
    if "Dialog" in tables:
        dialogs = len(query(hdb, "SELECT * FROM `Dialog`"))
        print(f"    向导对话框：{dialogs} 个" + ("（有 ⇒ 会问安装位置 ✓）" if dialogs else "（表在但是空的 ✗）"))
    else:
        dialogs = 0
        print("    向导对话框：**一张 UI 表都没有** ✗ ⇒ 双击是**全静默安装**（没有向导、没有进度、更没得选目录 ✗）")

    rows = query(hdb, "SELECT `Directory_`, `Name` FROM `Shortcut`") if "Shortcut" in tables else []
    desktop = [r for r in rows if r[0].lower().startswith("desktop")]
    print(f"    桌面快捷方式：{'有 ✓' if desktop else '**没有** ✗（装完桌面上找不到 ✗）'}")
    print(f"    开始菜单快捷方式：{'有 ✓' if len(rows) > len(desktop) else '**没有** ✗'}")

    if "Icon" in tables:
        ico = icon_sizes(hdb)
        print(f"    图标：{len(ico)} 个 " + ", ".join(f"{n}({sz} 字节)" for n, sz in ico))
    else:
        print("    图标：**没有 Icon 表** ✗")
    arp = prop(hdb, "ARPPRODUCTICON")
    print(f"    ARPPRODUCTICON：{arp or '**空** ✗（「应用和功能」里没图标 ✗）'}")

    loc = query(hdb, f"SELECT `Key`, `Name` FROM `RegLocator` WHERE `Signature_` = '{REMEMBER_SIG}'")
    app = query(hdb, f"SELECT `Property` FROM `AppSearch` WHERE `Signature_` = '{REMEMBER_SIG}'")
    if loc and app and app[0][0] == "INSTALLDIR":
        print(f"    记住安装位置：有 ✓ {loc[0][0]}\\{loc[0][1]} → INSTALLDIR ✓")
    else:
        print("    记住安装位置：**没有** ✗（重装不会默认选中上次那个目录 ✗）")

    try:
        rf = [r for r in query(hdb, "SELECT `WixRemoveFolderEx`, `Property` FROM `WixRemoveFolderEx`")
              if r[1].startswith("RM_RF")]
        if rf:
            print("    卸载清理：**会递归强删整个安装目录** ✗"
                  "（用户把应用装进一个还有别的东西的目录 ⇒ 卸载时那些东西一起没 ✗）")
        else:
            print("    卸载清理：只删自己装的文件 ＋ 只删空目录 ✓（不会碰用户的别的东西 ✓）")
    except Skip:
        print("    卸载清理：这张表不存在 ⇒ 本来就只删自己的 ✓")


def open_db(path, mode):
    hdb = wintypes.HANDLE()
    _check(msi.MsiOpenDatabaseW(path, ctypes.c_wchar_p(mode), ctypes.byref(hdb)), "打开 MSI")
    return hdb


def main():
    ap = argparse.ArgumentParser(description="修 jpackage 打出来的 msi")
    ap.add_argument("msi")
    ap.add_argument("--menu-name", default="AirControl", help="开始菜单文件夹名")
    ap.add_argument("--report", action="store_true", help="只看不改")
    args = ap.parse_args()

    try:
        hdb = open_db(args.msi, MSIDBOPEN_READONLY if args.report else MSIDBOPEN_TRANSACT)
    except OSError as e:
        print(f"   （不是能打开的 MSI ⇒ 跳过：{e}）")
        return 0

    if args.report:
        try:
            report(hdb)
        except Skip as e:
            print(f"   （这份 msi 认不出来 ⇒ 跳过：{e}）")
        finally:
            msi.MsiCloseHandle(hdb)
        return 0

    menu_target = None
    remember = None
    uninstall = None
    try:
        try:
            menu_target = patch_menu_name(hdb, args.menu_name)
        except Skip as e:
            print(f"   · 开始菜单目录名：跳过（{e}）", file=sys.stderr)
        try:
            remember = patch_remember_dir(hdb)
        except Skip as e:
            print(f"   · 记住安装位置：跳过（{e}）", file=sys.stderr)
        try:
            uninstall = patch_uninstall_safety(hdb)
        except Skip as e:
            print(f"   · 卸载安全：跳过（{e}）", file=sys.stderr)
        _check(msi.MsiDatabaseCommit(hdb), "提交")
    finally:
        msi.MsiCloseHandle(hdb)

    # ── 自己验自己：**重新只读打开**，把改过的读回来 ✓ ────────────────────────
    hdb2 = open_db(args.msi, MSIDBOPEN_READONLY)
    bad = []
    try:
        if menu_target is not None:
            got = query(hdb2, f"SELECT `DefaultDir` FROM `Directory` WHERE `Directory` = '{menu_target}'")
            want = f"AirControl|{args.menu_name}"
            if got and got[0][0] == want:
                print(f"   ✓ 开始菜单目录名：未知 → {args.menu_name}（读回校验 ✓）")
            else:
                bad.append(f"开始菜单目录名读回来是 {got!r}（期望 {want!r}）")
        if remember is not None:
            root, old_key = remember
            loc = query(hdb2, f"SELECT `Root`, `Key`, `Name` FROM `RegLocator` WHERE `Signature_` = '{REMEMBER_SIG}'")
            app = query(hdb2, f"SELECT `Property` FROM `AppSearch` WHERE `Signature_` = '{REMEMBER_SIG}'")
            reg = query(hdb2, f"SELECT `Value` FROM `Registry` WHERE `Registry` = '{REMEMBER_ID}'")
            if loc and app and app[0][0] == "INSTALLDIR" and reg and reg[0][0] == "[INSTALLDIR]":
                print(f"   ✓ 记住安装位置：{root}\\{REMEMBER_NAME} → INSTALLDIR（读回校验 ✓）")
                print(f"       （jpackage 原来那条 key 是 {old_key} —— 带版本号，跨版本必然读空 ✗，我们一行都没动它 ✓）")
            else:
                bad.append(f"记住安装位置读回来不对：locator={loc} appsearch={app} registry={reg}")
        if uninstall is not None:
            left = [r for r in query(hdb2, "SELECT `WixRemoveFolderEx`, `Property` FROM `WixRemoveFolderEx`")
                    if r[1].startswith("RM_RF")]
            if left:
                bad.append(f"卸载安全那条没删干净，还剩 {left}")
            else:
                print(f"   ✓ 卸载时不再递归强删整个安装目录（删了 {len(uninstall)} 行，读回校验 ✓）")
        report(hdb2)
    finally:
        msi.MsiCloseHandle(hdb2)

    if bad:
        for b in bad:
            print(f"   ❌ {b}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
