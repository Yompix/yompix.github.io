/* TRIGGERLINE for Windows — launcher by yompix.
   The whole game (one HTML page) is stored inside this exe. The launcher starts a tiny local server on 127.0.0.1
   and opens the game as an app window in Microsoft Edge (or Chrome) with its own profile, so the game never
   touches the player's browser data. The same server makes rooms for playing with friends on the same Wi-Fi.
   No admin rights, nothing installed into the system. The launcher ends when the game window is closed. */
#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#include <winsock2.h>
#include <windows.h>
#include <shlobj.h>
#include <shellapi.h>
#include <wchar.h>
#include "server.c"

#define APPDIR L"TRIGGERLINE"
#define TL_VERSION "0.1.0"
static const wchar_t *TITLE = L"TRIGGERLINE";

static int exists(const wchar_t *p) { DWORD a = GetFileAttributesW(p); return a != INVALID_FILE_ATTRIBUTES && !(a & FILE_ATTRIBUTE_DIRECTORY); }
static int regPath(HKEY root, const wchar_t *exe, wchar_t *out) {
  wchar_t key[256]; swprintf(key, 256, L"SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\%ls", exe);
  DWORD n = MAX_PATH * sizeof(wchar_t), type = 0; wchar_t buf[MAX_PATH] = { 0 };
  if (RegGetValueW(root, key, NULL, RRF_RT_REG_SZ, &type, buf, &n) != ERROR_SUCCESS) return 0;
  wchar_t *p = buf; if (*p == L'"') { p++; wchar_t *q = wcschr(p, L'"'); if (q) *q = 0; }
  if (!exists(p)) return 0; wcscpy(out, p); return 1;
}
/* Edge comes with every Windows 10/11; Chrome is the second choice */
static int findBrowser(wchar_t *out) {
  static const wchar_t *cand[] = {
    L"%ProgramFiles(x86)%\\Microsoft\\Edge\\Application\\msedge.exe", L"%ProgramFiles%\\Microsoft\\Edge\\Application\\msedge.exe", L"%LOCALAPPDATA%\\Microsoft\\Edge\\Application\\msedge.exe",
    L"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe", L"%ProgramFiles(x86)%\\Google\\Chrome\\Application\\chrome.exe", L"%LOCALAPPDATA%\\Google\\Chrome\\Application\\chrome.exe" };
  for (int i = 0; i < 6; i++) {
    if (i == 3) { if (regPath(HKEY_LOCAL_MACHINE, L"msedge.exe", out) || regPath(HKEY_CURRENT_USER, L"msedge.exe", out)) return 1; }
    wchar_t p[MAX_PATH]; DWORD n = ExpandEnvironmentStringsW(cand[i], p, MAX_PATH);
    if (n && n <= MAX_PATH && !wcsstr(p, L"%") && exists(p)) { wcscpy(out, p); return 1; }
  }
  return regPath(HKEY_LOCAL_MACHINE, L"chrome.exe", out) || regPath(HKEY_CURRENT_USER, L"chrome.exe", out);
}
static void fail(const wchar_t *msg) { MessageBoxW(NULL, msg, TITLE, MB_OK | MB_ICONWARNING); }

/* close the game window politely (the player pressed "Exit" in the menu) */
static DWORD browserPid = 0;
static BOOL CALLBACK closeWin(HWND h, LPARAM lp) { DWORD pid = 0; GetWindowThreadProcessId(h, &pid); if (pid == (DWORD)lp && IsWindowVisible(h)) PostMessageW(h, WM_CLOSE, 0, 0); return TRUE; }
/* bring an already open game window to the front */
static BOOL CALLBACK findGame(HWND h, LPARAM lp) { wchar_t t[64]; (void)lp; if (GetWindowTextW(h, t, 64) && wcscmp(t, L"TRIGGERLINE") == 0 && IsWindowVisible(h)) { ShowWindow(h, SW_RESTORE); SetForegroundWindow(h); return FALSE; } return TRUE; }

int WINAPI wWinMain(HINSTANCE hi, HINSTANCE prev, PWSTR cmd, int show) {
  (void)prev; (void)show;
  int selftest = cmd && wcsstr(cmd, L"--selftest") != NULL;
  int serveOnly = cmd && wcsstr(cmd, L"--serve-only") != NULL; /* for the automatic build check */
  HANDLE mtx = CreateMutexW(NULL, FALSE, L"Local\\TRIGGERLINE.yompix");
  if (mtx && GetLastError() == ERROR_ALREADY_EXISTS && !selftest && !serveOnly) { EnumWindows(findGame, 0); return 0; }

  HRSRC rs = FindResourceW(hi, L"GAME", (LPCWSTR)RT_RCDATA); HGLOBAL rg = rs ? LoadResource(hi, rs) : NULL;
  const BYTE *data = rg ? (const BYTE *)LockResource(rg) : NULL; DWORD size = rs ? SizeofResource(hi, rs) : 0;
  if (!data || size < 1000) { if (!selftest) fail(L"\x0424\x0430\x0439\x043B \x0438\x0433\x0440\x044B \x043F\x043E\x0432\x0440\x0435\x0436\x0434\x0451\x043D. \x0421\x043A\x0430\x0447\x0430\x0439 exe \x0437\x0430\x043D\x043E\x0432\x043E."); return 3; } /* Файл игры повреждён. Скачай exe заново. */

  WSADATA wd; if (WSAStartup(MAKEWORD(2, 2), &wd) != 0) { if (!selftest) fail(L"Winsock"); return 4; }
  int port = tl_server_start(data, size, TL_VERSION);
  if (!port) { if (!selftest) fail(L"\x041D\x0435 \x0443\x0434\x0430\x043B\x043E\x0441\x044C \x0437\x0430\x043F\x0443\x0441\x0442\x0438\x0442\x044C \x0438\x0433\x0440\x0443 (\x043F\x043E\x0440\x0442\x044B \x0437\x0430\x043D\x044F\x0442\x044B)."); return 5; } /* Не удалось запустить игру (порты заняты). */
  wchar_t url[64]; swprintf(url, 64, L"http://127.0.0.1:%d/", port);

  PWSTR base = NULL; if (SHGetKnownFolderPath(&FOLDERID_LocalAppData, 0, NULL, &base) != S_OK || !base) return 6;
  wchar_t root[MAX_PATH], prof[MAX_PATH];
  swprintf(root, MAX_PATH, L"%ls\\%ls", base, APPDIR); CoTaskMemFree(base);
  swprintf(prof, MAX_PATH, L"%ls\\profile", root);
  CreateDirectoryW(root, NULL); CreateDirectoryW(prof, NULL);
  wchar_t br[MAX_PATH] = { 0 }; int haveBr = findBrowser(br);

  if (selftest || serveOnly) { /* used by the automatic build check */
    wchar_t rep[MAX_PATH]; DWORD n = GetTempPathW(MAX_PATH, rep); if (!n || n > MAX_PATH - 32) return 7;
    wcscat(rep, L"triggerline-selftest.txt");
    FILE *f = _wfopen(rep, L"w, ccs=UTF-8"); if (f) { fwprintf(f, L"size=%lu\nurl=%ls\nbrowser=%ls\n", (unsigned long)size, url, haveBr ? br : L"(none)"); fclose(f); }
    if (selftest) return haveBr ? 0 : 2;
    DWORD t0 = GetTickCount();
    while (GetTickCount() - t0 < 20 * 60 * 1000) if (tl_server_poll(200)) break; /* serve for the checks, at most 20 minutes */
    return 0;
  }

  HANDLE proc = NULL;
  if (haveBr) {
    wchar_t cl[MAX_PATH * 6];
    swprintf(cl, sizeof cl / sizeof cl[0],
      L"\"%ls\" --app=\"%ls\" --user-data-dir=\"%ls\" --no-first-run --no-default-browser-check --disable-sync --disable-background-networking "
      L"--disable-component-update --no-pings --disable-features=Translate,msEdgeSidebarV2,msUndersideButton,msImplicitSignin --autoplay-policy=no-user-gesture-required "
      L"--hide-crash-restore-bubble --start-maximized --window-size=1280,760", br, url, prof);
    STARTUPINFOW si; PROCESS_INFORMATION pi; memset(&si, 0, sizeof si); si.cb = sizeof si; memset(&pi, 0, sizeof pi);
    if (CreateProcessW(br, cl, NULL, NULL, FALSE, 0, NULL, root, &si, &pi)) { proc = pi.hProcess; browserPid = pi.dwProcessId; CloseHandle(pi.hThread); }
  }
  if (!proc) ShellExecuteW(NULL, L"open", url, NULL, NULL, SW_SHOWNORMAL); /* no Edge/Chrome: the default browser */

  /* serve until the game window is gone: the browser process ended and the page has not come back for a while */
  DWORD lastPage = GetTickCount(), start = GetTickCount();
  for (;;) {
    if (tl_server_poll(150)) { /* "Exit" in the menu */
      if (browserPid) EnumWindows(closeWin, (LPARAM)browserPid);
      DWORD t = GetTickCount(); while (proc && WaitForSingleObject(proc, 50) == WAIT_TIMEOUT && GetTickCount() - t < 4000) tl_server_poll(50);
      if (proc && WaitForSingleObject(proc, 0) == WAIT_TIMEOUT) TerminateProcess(proc, 0);
      break;
    }
    if (ctl()) lastPage = GetTickCount();
    int browserGone = !proc || WaitForSingleObject(proc, 0) != WAIT_TIMEOUT;
    if (browserGone && GetTickCount() - lastPage > 8000 && GetTickCount() - start > 30000) break;
  }
  closeRoom();
  WSACleanup();
  return 0;
}
