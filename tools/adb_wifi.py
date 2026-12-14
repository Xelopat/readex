"""Small Windows launcher for Android's Wireless debugging (Android 11+)."""
import ctypes
import io
import os
import secrets
import shutil
import subprocess
import sys
import time
import tkinter as tk
from ipaddress import ip_address
from pathlib import Path
from queue import Empty, Queue
from threading import Thread
from tkinter import ttk

LOCAL = Path(__file__).resolve().parents[1] / ".local" / "adb-wifi"
LAST = LOCAL / "last-device.txt"
sys.path.insert(0, str(LOCAL))
try:
    import segno
except ImportError:
    segno = None


def find_adb():
    for sdk in (os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT"),
                Path.home() / "AppData/Local/Android/Sdk"):
        if sdk and (exe := Path(sdk) / "platform-tools/adb.exe").is_file():
            return str(exe)
    return shutil.which("adb") or "adb"


ADB = find_adb()


def adb(*args, code=None):
    p = subprocess.run([ADB, *args], input=(code or "") + "\n", capture_output=True,
                       encoding="utf-8", errors="replace", timeout=12,
                       creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    if p.returncode:
        lines = (p.stderr or p.stdout).strip().splitlines()
        raise RuntimeError(lines[-1] if lines else "Ошибка ADB")
    return p.stdout.strip()


def endpoint(value):
    host, _, port = value.strip().rpartition(":")
    if not port.isascii() or not port.isdecimal() or not 1 <= int(port) <= 65535:
        raise ValueError
    address = ip_address(host.strip("[]"))
    return f"[{address}]:{port}" if address.version == 6 else f"{address}:{port}"


def services(output, kind="connect"):
    found = {}
    for line in output.splitlines():
        fields = line.split()
        if len(fields) >= 3 and fields[1].rstrip(".") == f"_adb-tls-{kind}._tcp":
            try:
                found[fields[0]] = endpoint(fields[2])
            except ValueError:
                continue
    return found


def wireless(output):
    devices = {}
    for line in output.splitlines():
        fields = line.split()
        if len(fields) < 2 or fields[1] != "device":
            continue
        serial = fields[0]
        if ":" in serial or "._adb-tls-connect._tcp" in serial:
            model = next((f[6:] for f in fields if f.startswith("model:")), "Android")
            devices[serial] = model.replace("_", " ")
    return devices


def connected(devices, name, addr):
    for serial in devices:
        if serial == addr or (name and serial.rstrip(".") == name + "._adb-tls-connect._tcp"):
            return serial


def connect(addr, name=""):
    devices = wireless(adb("devices", "-l"))
    serial = connected(devices, name, addr)
    if not serial:
        adb("connect", addr)
        for _ in range(8):
            devices = wireless(adb("devices", "-l"))
            serial = connected(devices, name, addr)
            if serial:
                break
            time.sleep(.25)
    if not serial or adb("-s", serial, "get-state") != "device":
        raise RuntimeError("Нет подключения. Проверьте порт или выполните сопряжение.")
    if not name:
        name = next((n for n, a in services(adb("mdns", "services")).items() if a == addr), "")
    if name:
        LOCAL.mkdir(parents=True, exist_ok=True)
        LAST.write_text(name, encoding="utf-8")
    return devices[serial], serial


def pair(addr, code):
    if "successfully paired" not in adb("pair", addr, code=code).lower():
        raise RuntimeError("Сопряжение не удалось. Получите новый код на телефоне.")
    host = addr.rsplit(":", 1)[0]
    for _ in range(10):
        for name, target in services(adb("mdns", "services")).items():
            if target.rsplit(":", 1)[0] == host and target != addr:
                return connect(target, name)
        time.sleep(.5)
    return None


class Window:
    def __init__(self, root):
        self.root = root
        root.title("ADB  ·  Wi-Fi")
        root.resizable(False, False)
        root.configure(bg="white")
        self.results = Queue()
        self.last = LAST.read_text(encoding="utf-8").strip() if LAST.exists() else ""
        self.busy = False
        self.targets = {}
        self.auto = True
        self.mode = ""
        self.panel = tk.Frame(root, bg="white", padx=22, pady=18)
        self.panel.pack(fill="both")
        self.label("Отладка по Wi-Fi", 16, bold=True)
        self.status = self.label("Ищу телефон в локальной сети…", 10)
        self.body = tk.Frame(self.panel, bg="white")
        self.body.pack(fill="x", pady=(12, 0))
        self.home()
        root.after(100, self.poll)

    def label(self, text, size=10, parent=None, bold=False):
        widget = tk.Label(parent or self.panel, text=text, anchor="w", justify="left",
                          wraplength=self.root.winfo_fpixels("310p"), bg="white", fg="#183452",
                          font=("Segoe UI", size, "bold" if bold else "normal"))
        widget.pack(fill="x", pady=3)
        return widget

    def buttons(self, *items):
        row = tk.Frame(self.body, bg="white")
        row.pack(fill="x", pady=(10, 0))
        for text, action in items:
            ttk.Button(row, text=text, command=action, padding=(8, 6)).pack(
                side="left", expand=True, fill="x", padx=2)

    def reset(self, mode):
        self.mode = mode
        for widget in self.body.winfo_children():
            widget.destroy()

    def home(self):
        self.reset("home")
        self.label("Включите «Отладку по Wi-Fi» в параметрах разработчика. "
                   "Телефон и компьютер должны быть в одной сети.", parent=self.body)
        self.label("IP-адрес и порт подключения", parent=self.body, bold=True)
        self.address = ttk.Combobox(self.body, width=42, font=("Consolas", 11))
        self.address.pack(fill="x", ipady=4)
        self.address.bind("<Return>", lambda _: self.manual())
        self.address.bind("<KeyPress>", lambda _: setattr(self, "auto", False))
        self.address.bind("<<ComboboxSelected>>", lambda _: setattr(self, "auto", False))
        self.buttons(("Подключить", self.manual), ("Сопряжение", self.pairing))
        self.scan()

    def scan(self):
        if self.mode == "home" and not self.busy:
            self.run(lambda: (services(adb("mdns", "services")), wireless(adb("devices", "-l"))),
                     self.discovered)

    def discovered(self, result):
        targets, devices = result
        self.targets = targets
        self.address["values"] = tuple(targets.values())
        if self.auto:
            addr = targets.get(self.last)
            serial = connected(devices, self.last, addr)
            if serial:
                self.ready((devices[serial], serial))
                return
            if addr:
                self.address.set(addr)
                self.manual()
                return
            if len(targets) == 1:
                self.address.set(next(iter(targets.values())))
            self.status.config(text="Выберите адрес телефона." if targets else
                               "Поиск продолжается. Можно ввести адрес вручную.")
        if self.auto:
            self.root.after(2400, self.scan)

    def manual(self):
        if self.busy:
            return
        self.auto = False
        try:
            addr = endpoint(self.address.get())
        except ValueError:
            self.status.config(text="Введите адрес с экрана отладки, например 192.168.1.10:37123")
            return
        name = next((n for n, a in self.targets.items() if a == addr), "")
        self.status.config(text="Подключаюсь…")
        self.run(lambda: connect(addr, name), self.ready)

    def ready(self, result):
        if not result:
            self.auto = False
            self.home()
            self.address.set("")
            self.status.config(text="Сопряжение выполнено. Введите IP и порт с основного экрана отладки.")
            return
        model, serial = result
        self.reset("connected")
        self.status.config(text="●  Подключено   ·   " + model, fg="#087453")
        self.label(serial, 11, self.body, True)
        self.label("Окно можно закрыть. Соединение ADB сохранится.", parent=self.body)

        def copy():
            self.root.clipboard_clear()
            self.root.clipboard_append(serial)
            self.status.config(text="Адрес скопирован")

        self.buttons(("Скопировать адрес", copy), ("Другой телефон", self.back),
                     ("Закрыть", self.root.destroy))

    def back(self):
        if self.busy:
            return
        self.auto = False
        self.status.config(text="Выберите адрес или выполните сопряжение.", fg="#183452")
        self.home()

    def pairing(self):
        if self.busy:
            return
        self.reset("pair")
        self.status.config(text="Откройте «Отладка по Wi-Fi» на телефоне.")
        self.label("По коду сопряжения", parent=self.body, bold=True)
        self.label("Введите IP:порт из окна сопряжения. Порт здесь отличается "
                   "от порта подключения.", parent=self.body)
        self.address = ttk.Entry(self.body, width=42, font=("Consolas", 11))
        self.address.pack(fill="x", ipady=4)
        self.label("Код из 6 цифр", parent=self.body)
        self.code = ttk.Entry(self.body, show="•", font=("Consolas", 11))
        self.code.pack(fill="x", ipady=4, pady=6)
        self.code.bind("<Return>", lambda _: self.by_code())
        self.buttons(("Назад", self.back), ("По QR-коду", self.qr), ("Сопрячь", self.by_code))
        self.run(lambda: services(adb("mdns", "services"), "pairing"), self.suggest)

    def suggest(self, pairs):
        if len(pairs) == 1 and not self.address.get():
            self.address.insert(0, next(iter(pairs.values())))

    def by_code(self):
        if self.busy:
            return
        try:
            addr = endpoint(self.address.get())
            code = self.code.get().strip()
            if not (code.isascii() and code.isdigit() and len(code) == 6):
                raise ValueError
        except ValueError:
            self.status.config(text="Нужны IP:порт и 6 цифр из окна сопряжения.")
            return
        self.start_pair(addr, code)

    def qr(self):
        if self.busy:
            return
        if not segno:
            self.status.config(text="Для QR нужен пакет segno. Можно использовать код из 6 цифр.")
            return
        self.reset("qr")
        self.status.config(text="На телефоне выберите «Сопряжение с помощью QR-кода».")
        name = "studio-" + secrets.token_hex(7)
        password = secrets.token_hex(10)
        image = io.BytesIO()
        segno.make_qr(f"WIFI:T:ADB;S:{name};P:{password};;").save(image, kind="png", scale=6)
        photo = tk.PhotoImage(data=image.getvalue())
        self.photo = photo
        tk.Label(self.body, image=photo, bg="white").pack()
        self.buttons(("Назад", self.back), ("Новый QR-код", self.qr))
        until = time.monotonic() + 120

        def check(pairs):
            if time.monotonic() >= until:
                self.status.config(text="Время истекло. Создайте новый QR-код.")
            elif name in pairs:
                self.start_pair(pairs[name], password)
            else:
                self.root.after(900, scan)

        def scan():
            if self.mode == "qr" and self.photo is photo:
                self.run(lambda: services(adb("mdns", "services"), "pairing"), check)

        scan()

    def start_pair(self, addr, code):
        self.status.config(text="Выполняю сопряжение…")
        self.run(lambda: pair(addr, code), self.ready)

    def run(self, job, done):
        self.busy = True

        def work():
            try:
                self.results.put((done, job()))
            except FileNotFoundError:
                self.results.put((None, "Не найден adb.exe. Укажите Android SDK в ANDROID_HOME."))
            except subprocess.TimeoutExpired:
                self.results.put((None, "Телефон не ответил. Проверьте сеть и порт."))
            except (OSError, RuntimeError) as error:
                self.results.put((None, str(error)))
        Thread(target=work, daemon=True).start()

    def poll(self):
        try:
            done, result = self.results.get_nowait()
            self.busy = False
            if done:
                done(result)
            else:
                self.status.config(text=result)
        except Empty:
            pass
        self.root.after(100, self.poll)


if __name__ == "__main__":
    if sys.platform == "win32":
        ctypes.windll.user32.SetProcessDPIAware()
    root = tk.Tk()
    Window(root)
    root.mainloop()
