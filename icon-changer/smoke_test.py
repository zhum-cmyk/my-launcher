"""Uses the app in an emulator the way a person would and fails on any crash."""
import io
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

PKG = "kz.mylauncher.icons"


def adb(*args):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120).stdout


def texts():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    raw = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        return [n.attrib for n in ET.fromstring(raw).iter("node")]
    except ET.ParseError:
        return []


def tap(pattern, tries=12):
    for _ in range(tries):
        for n in texts():
            label = n.get("text") or n.get("content-desc") or ""
            if re.fullmatch(pattern, label, re.I):
                a, b, c, d = map(int, re.findall(r"\d+", n["bounds"]))
                adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
                print("tapped:", label, flush=True)
                time.sleep(2)
                return
        time.sleep(2)
    raise SystemExit(f"not found: {pattern}; on screen: {[n.get('text') for n in texts() if n.get('text')]}")


def check(ok, what):
    print(("OK   " if ok else "FAIL ") + what, flush=True)
    if not ok:
        print(adb("logcat", "-d", "-t", "300"))
        raise SystemExit(1)


START = ("shell", "am", "start", "-W", "-n", PKG + "/.IconApp\\$Main")
adb("logcat", "-c")
adb("shell", "mkdir", "-p", "/sdcard/Honor/Themes")
adb(*START)
time.sleep(4)
tap("Заменить все")
tap("Круглые")
tap("Применить в Honor")
tap("Выбрать папку")
tap("Use this folder")
tap("Allow")
time.sleep(5)
status = " ".join(n.get("text", "") for n in texts())
m = re.search(r"Иконок в теме: (\d+)", status)
check(bool(m) and int(m[1]) > 3, f"theme is saved: {m and m[0]}")
adb("pull", "/sdcard/Honor/Themes/My Icons 1.hnt", "theme.hnt")
with zipfile.ZipFile("theme.hnt") as z:
    check(z.testzip() is None and "preview/" in z.namelist(), f"theme file: {z.namelist()}")
    check(z.getinfo("icons").compress_type == zipfile.ZIP_STORED, "icons archive is stored as HONOR expects")
    check(ET.fromstring(z.read("description.xml")).findtext("title") == "My Icons 1", "theme title")
    with zipfile.ZipFile(io.BytesIO(z.read("icons"))) as icons:
        sizes = {struct.unpack(">II", icons.read(n)[16:24]) for n in icons.namelist()}
        check(sizes == {(192, 192)} and len(icons.namelist()) == int(m[1]), f"icon sizes {sizes}: {icons.namelist()}")
tap("Закрыть")
tap("Применить в Honor")
time.sleep(4)
check("My Icons 2" in " ".join(n.get("text", "") for n in texts()), "second theme needs no folder question")
tap("Закрыть")
tap("Поиск приложения")
adb("shell", "input", "text", "Sett")
time.sleep(2)
tap("Settings")
tap("Создать ярлык на главном экране")
tap("(Add automatically|Add to home screen|Add)")
time.sleep(3)
adb(*START)
time.sleep(2)
tap("Вернуть родные")
tap("Вернуть")
time.sleep(3)
check("заменено иконок: 0" in " ".join(n.get("text", "") for n in texts()), "native icons are back")
log = adb("logcat", "-d")
check(not ("FATAL EXCEPTION" in log and f"Process: {PKG}" in log), "no crashes")
