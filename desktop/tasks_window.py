"""Окно «Задачи» для Regeona_Monday.

То же приложение, что и на телефоне (папка tasks_web рядом с программой),
внутри QWebEngineView. Данные синхронизируются через Supabase самим
веб-приложением; этот модуль только:
  * держит страницу загруженной всё время работы программы (для напоминаний);
  * показывает напоминания уведомлением Windows (значок в трее);
  * даёт create_monday_task(...) — создать задачу по зданию в папке «Monday».
"""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

from PySide6.QtCore import QUrl, Qt, QTimer, Signal
from PySide6.QtGui import QIcon, QAction
from PySide6.QtWidgets import QMainWindow, QSystemTrayIcon, QMenu, QApplication
from PySide6.QtWebEngineCore import (QWebEnginePage, QWebEngineProfile,
                                     QWebEngineScript, QWebEngineSettings)
from PySide6.QtWebEngineWidgets import QWebEngineView


def _base_dir() -> Path:
    if getattr(sys, "frozen", False):
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parent


def web_dir() -> Path:
    return _base_dir() / "tasks_web"


def data_dir() -> Path:
    d = _base_dir() / "data" / "tasks_profile"
    d.mkdir(parents=True, exist_ok=True)
    return d


class _Page(QWebEnginePage):
    notify = Signal(str, str, str)  # id, title, body

    def javaScriptConsoleMessage(self, level, message, line, source):  # noqa: N802
        if message.startswith("__RT_NOTIFY__"):
            try:
                o = json.loads(message[len("__RT_NOTIFY__"):])
                self.notify.emit(str(o.get("id", "")), o.get("title", ""), o.get("body", ""))
            except Exception:
                pass

    def acceptNavigationRequest(self, url, nav_type, is_main):  # noqa: N802
        # внешние ссылки (Waze, Google Maps, сайты) — в обычном браузере
        if url.scheme() in ("http", "https", "tel", "mailto", "waze", "geo"):
            from PySide6.QtGui import QDesktopServices
            QDesktopServices.openUrl(url)
            return False
        return super().acceptNavigationRequest(url, nav_type, is_main)


class TasksWindow(QMainWindow):
    """Создаётся один раз при запуске программы и живёт до выхода.
    show_tasks() показывает окно; закрытие окна только прячет его."""

    def __init__(self, parent=None, app_icon: QIcon | None = None):
        super().__init__(parent)
        self.setWindowTitle("Задачи — Regeona")
        self.resize(1360, 860)
        self.setMinimumSize(1000, 600)
        if app_icon:
            self.setWindowIcon(app_icon)

        self.profile = QWebEngineProfile("regeona-tasks", self)
        self.profile.setPersistentStoragePath(str(data_dir()))
        self.profile.setCachePath(str(data_dir() / "cache"))
        self.profile.setPersistentCookiesPolicy(QWebEngineProfile.ForcePersistentCookies)

        flag = QWebEngineScript()
        flag.setName("desktop-flag")
        flag.setSourceCode("window.DESKTOP=true;")
        flag.setInjectionPoint(QWebEngineScript.DocumentCreation)
        flag.setWorldId(QWebEngineScript.MainWorld)
        flag.setRunsOnSubFrames(False)
        self.profile.scripts().insert(flag)

        self.page = _Page(self.profile, self)
        s = self.page.settings()
        s.setAttribute(QWebEngineSettings.LocalContentCanAccessRemoteUrls, True)
        s.setAttribute(QWebEngineSettings.LocalStorageEnabled, True)
        s.setAttribute(QWebEngineSettings.JavascriptCanAccessClipboard, True)
        self.page.notify.connect(self._on_notify)

        self.view = QWebEngineView(self)
        self.view.setPage(self.page)
        self.view.setContextMenuPolicy(Qt.NoContextMenu)
        self.setCentralWidget(self.view)

        self._loaded = False
        self._pending: list[str] = []
        self.page.loadFinished.connect(self._on_loaded)
        self.view.load(QUrl.fromLocalFile(str(web_dir() / "index.html")))

        self.tray = QSystemTrayIcon(app_icon or QIcon(), self)
        menu = QMenu()
        act = QAction("Открыть задачи", menu)
        act.triggered.connect(self.show_tasks)
        menu.addAction(act)
        self.tray.setContextMenu(menu)
        self.tray.setToolTip("Regeona — задачи")
        self.tray.activated.connect(lambda r: self.show_tasks() if r == QSystemTrayIcon.Trigger else None)
        self.tray.messageClicked.connect(self._open_last)
        self.tray.show()
        self._last_id = ""

    # ---------- служебное ----------
    def _on_loaded(self, ok: bool):
        self._loaded = ok
        for js in self._pending:
            self.page.runJavaScript(js)
        self._pending.clear()

    def _js(self, code: str):
        if self._loaded:
            self.page.runJavaScript(code)
        else:
            self._pending.append(code)

    def _on_notify(self, tid: str, title: str, body: str):
        self._last_id = tid
        self.tray.showMessage(title or "Напоминание", body or "", QSystemTrayIcon.Information, 15000)
        QApplication.beep()

    def _open_last(self):
        self.show_tasks()
        if self._last_id:
            self._js(f"window.__openTask && window.__openTask({json.dumps(self._last_id)})")

    def closeEvent(self, e):  # noqa: N802
        e.ignore()
        self.hide()

    # ---------- для Regeona_Monday ----------
    def show_tasks(self):
        self.showNormal()
        self.raise_()
        self.activateWindow()
        self._js("window.__syncNow && window.__syncNow()")

    def create_monday_task(self, *, address: str, mitham: str = "", cabinet: str = "",
                           bid: str = "", city: str = "", title: str = "", notes: str = "",
                           day: int | None = 0, extra_fields: list[dict] | None = None,
                           open_editor: bool = True, worker: str = "", workers: list[dict] | None = None):
        """Создаёт задачу в папке Monday › <מתחם> и открывает её для правки."""
        o = {"address": address, "mitham": mitham, "cabinet": cabinet, "bid": bid,
             "city": city, "title": title or address, "notes": notes, "day": day,
             "fields": extra_fields or [], "open": open_editor, "worker": worker,
             "workers": workers or []}
        if open_editor:
            self.show_tasks()
        self._js(f"window.__mondayTask && window.__mondayTask({json.dumps(o, ensure_ascii=False)})")

    def create_monday_tasks(self, items: list[dict], workers: list[dict] | None = None):
        """Несколько зданий сразу: один выбор папки, по задаче на здание."""
        self.show_tasks()
        self._js(f"window.__mondayTasks && window.__mondayTasks({json.dumps(items, ensure_ascii=False)},"
                 f"{json.dumps(workers or [], ensure_ascii=False)})")

    def shutdown(self):
        self.tray.hide()
        self.page.deleteLater()
