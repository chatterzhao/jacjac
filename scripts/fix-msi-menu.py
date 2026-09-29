"""把 MSI 的 Directory 表里那个“未知”目录名换成产品名。

## 为什么需要它（2026-09-27 实测 ✓）

jpackage 只声明 `ProductLanguage=1033`（英文）✓，而 **WiX v3 的本地化字符串在这台中文
Windows 上取不到** ✓ ⇒ MSI 的 `Directory` 表里那个 `DefaultDir` **字面就是 `未知`** ✓ ⇒
装完开始菜单里那个文件夹就叫 **`未知`** ✓：
`…\\Start Menu\\Programs\\未知\\AirControl.lnk` ✓

这不是我们写的字 ✗（报告出来的 ✓）。实测「只给 `--vendor`」改不掉它 ✗ ——
那只改 `Manufacturer` ✓（那个已生效 ✓）。所以这里直接改 MSI 自己的表 ✓，
而**我们本来就在改产物名** ✓（见 `pack-daemon-jpackage.sh` ③.6 ✓），同一步做完 ✓。

## 为什么用 ctypes 而不是 pywin32（实测踩过 ✓）

第一版用 `win32com.client` 写 ✓，在这台机器上**读记录就炸** ✗：

    pywintypes.com_error: (-2147352573, '找不到成员。', None, None)

（`rec.StringData(2)` 这一步 ✓ —— MSI 的 record 是动态派发 ✓，pywin32 绑不上 ✓。）
⇒ 改成 **ctypes 直调 `msi.dll`** ✓：确定 ✓、不留依赖 ✓（本机装不装 pywin32 都一样能跑 ✓）。

## ⚠️ ctypes 调 msi.dll 的两个坑（两个都实测踩到了 ✓，别再踩 ✓）

① **必须声明 `argtypes` / `restype`** ✗✓ —— 不声明时 ctypes 把 `HANDLE` 当 32 位 int 传 ✓，
   于是 MSI 那边拿到的句柄是坏的 ✓（实测：能开库、能查、**一读字符串就每一格都报错** ✓，
   看着像"表坏了" ✗，其实是调用约定 ✗）。
② **`MsiRecordGetStringW` 的第 4 个参数是【入参】** ✗✓ —— 它要的是"**缓冲区能装多少个字符**" ✓，
   **得自己先填上** ✓。填 0 的话 MSI 每次都回 `234 (ERROR_MORE_DATA)` ✓ ——
   实测连一个 **2 个字符**的格子（`未知` ✓）都回 234 ✓，非常误导 ✓
   （那两个字符的长度它确实写回来了 ✓，但写回的是"**它要多少**" ✓，不是你给了多少 ✓）。

## 用法与判据

    fix-msi-menu.py <msi> <想要的文件夹名>

改完**自己重开一遍表读回来**核对 ✓（自己验自己 ✓）；不是 msi / 表里没有那条 ⇒ 什么都不做并退 0 ✓
（调用方据此打一句"跳过" ✓，**绝不因此让打包失败** ✗）。
"""
import ctypes
import io
import sys
from ctypes import wintypes

# ⚠️⚠️ **Windows 上 Python 的 stdout 默认是 GBK** ✗✓（2026-09-27 实测又踩一次 ✓，
#    和 `check-shell-cjk-vars.sh` / `roadmap-add.sh` 里记的是同一族 ✓）：
#    脚本最后那句 `print("✓ 已改成…")` 里的 `✓` 在 GBK 里编不出来 ✓ ⇒
#    `UnicodeEncodeError: 'gbk' codec can't encode character '\u2713'` ✓ ——
#    **而它在 MSI 已经写完、已经 commit 之后才炸** ✗✓ ⇒ 退出码 1 ⇒
#    打包脚本据此报「开始菜单目录名没改成」✓，**其实改成了** ✓（实测：开始菜单里
#    确实是 `Programs\AirControl\AirControl.lnk` ✓）。**一句打印把结论说反了** ✗。
#    ⇒ 钉成 UTF-8 ✓（macOS/Linux 本来就是 ✓）。
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

msi = ctypes.WinDLL("msi.dll")

# 坑①：**必须声明**（见上面那段注释）✓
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


def _check(rc: int, what: str) -> None:
    if rc != ERROR_SUCCESS:
        raise OSError(f"{what} 失败，MSI 错误码 {rc}")


def _get_string(hrec, field: int) -> str:
    """取记录里的字符串（坑②：`size` 要先填成缓冲区长度 ✓）。"""
    buf = ctypes.create_unicode_buffer(4096)
    size = wintypes.DWORD(len(buf))
    rc = msi.MsiRecordGetStringW(hrec, field, buf, ctypes.byref(size))
    if rc == ERROR_MORE_DATA:
        buf = ctypes.create_unicode_buffer(size.value + 1)
        size = wintypes.DWORD(len(buf))
        rc = msi.MsiRecordGetStringW(hrec, field, buf, ctypes.byref(size))
    _check(rc, f"MsiRecordGetStringW(field={field})")
    return buf.value


def main() -> int:
    if len(sys.argv) != 3:
        print("用法：fix-msi-menu.py <msi> <文件夹名>", file=sys.stderr)
        return 2
    path, want = sys.argv[1], sys.argv[2]

    hdb = wintypes.HANDLE()
    try:
        _check(msi.MsiOpenDatabaseW(path, ctypes.c_wchar_p(MSIDBOPEN_TRANSACT), ctypes.byref(hdb)), "打开 MSI")
    except OSError as e:
        print(f"   （不是能改的 MSI ⇒ 跳过：{e}）")
        return 0

    try:
        hview = wintypes.HANDLE()
        _check(
            msi.MsiDatabaseOpenViewW(hdb, "SELECT `Directory`, `DefaultDir` FROM `Directory`", ctypes.byref(hview)),
            "建查询",
        )
        _check(msi.MsiViewExecute(hview, None), "执行查询")

        target_id = None
        while True:
            hrec = wintypes.HANDLE()
            rc = msi.MsiViewFetch(hview, ctypes.byref(hrec))
            if rc == ERROR_NO_MORE_ITEMS:
                break
            _check(rc, "取记录")
            try:
                # ⚠️ **一行读失败不能带走整轮** ✓（2026-09-27 实测 ✓）：第一版这里直接 `_check` ✓，
                #    于是某一格回 234 就把脚本打死了 ✗ —— 而我们要找的那一行**可能还在后面** ✓。
                #    改成 try/except 跳过这一行 ✓，并把原因打出来 ✓（别静默 ✗）。
                try:
                    if _get_string(hrec, 2) == "未知":
                        target_id = _get_string(hrec, 1)
                        break
                except OSError as e:
                    print(f"   （跳过一行：{e}）", file=sys.stderr)
            finally:
                msi.MsiCloseHandle(hrec)
        msi.MsiViewClose(hview)
        msi.MsiCloseHandle(hview)

        if target_id is None:
            print("   （Directory 表里没有「未知」—— 这一版不需要改 ✓）")
            return 0

        sql = f"UPDATE `Directory` SET `DefaultDir` = 'AirControl|{want}' WHERE `Directory` = '{target_id}'"
        hupd = wintypes.HANDLE()
        _check(msi.MsiDatabaseOpenViewW(hdb, sql, ctypes.byref(hupd)), "建更新")
        _check(msi.MsiViewExecute(hupd, None), "执行更新")
        msi.MsiViewClose(hupd)
        msi.MsiCloseHandle(hupd)
        _check(msi.MsiDatabaseCommit(hdb), "提交")
    finally:
        msi.MsiCloseHandle(hdb)

    # 自己验自己：重新只读打开，把那一行读回来
    hdb2 = wintypes.HANDLE()
    _check(msi.MsiOpenDatabaseW(path, ctypes.c_wchar_p(MSIDBOPEN_READONLY), ctypes.byref(hdb2)), "重开 MSI")
    try:
        hview2 = wintypes.HANDLE()
        sql2 = f"SELECT `DefaultDir` FROM `Directory` WHERE `Directory` = '{target_id}'"
        _check(msi.MsiDatabaseOpenViewW(hdb2, sql2, ctypes.byref(hview2)), "建校验查询")
        _check(msi.MsiViewExecute(hview2, None), "执行校验查询")
        hrec2 = wintypes.HANDLE()
        got = None
        if msi.MsiViewFetch(hview2, ctypes.byref(hrec2)) == ERROR_SUCCESS:
            try:
                got = _get_string(hrec2, 1)
            finally:
                msi.MsiCloseHandle(hrec2)
        msi.MsiViewClose(hview2)
        msi.MsiCloseHandle(hview2)
    finally:
        msi.MsiCloseHandle(hdb2)

    if got != f"AirControl|{want}":
        print(f"   ❌ 改完读回来还是 {got!r}（期望 AirControl|{want}）", file=sys.stderr)
        return 1
    print(f"   ✓ 开始菜单目录名已从「未知」改成 {want}（读回校验通过 ✓）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
