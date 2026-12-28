/* «Пацаны в ударе» for Windows — small launcher by yompix.
   The whole game (one HTML file) is stored inside this exe. On start it is copied to
   %LOCALAPPDATA%\PatsanyVUdare\game\ and opened as an app window in Microsoft Edge (or Chrome)
   with its own profile, so the game never touches the player's browser data.
   No admin rights, no network access of its own, nothing installed into the system. */
#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#include <windows.h>
#include <shlobj.h>
#include <shellapi.h>
#include <wchar.h>
#include <stdio.h>

#define APPDIR L"PatsanyVUdare"
static const wchar_t *TITLE = L"\x041F\x0430\x0446\x0430\x043D\x044B \x0432 \x0443\x0434\x0430\x0440\x0435"; /* Пацаны в ударе */

static int exists(const wchar_t *p) { DWORD a = GetFileAttributesW(p); return a != INVALID_FILE_ATTRIBUTES && !(a & FILE_ATTRIBUTE_DIRECTORY); }

/* same bytes already on disk? then don't rewrite */
static int sameFile(const wchar_t *path, const BYTE *data, DWORD size) {
  HANDLE h = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL);
  if (h == INVALID_HANDLE_VALUE) return 0;
  LARGE_INTEGER sz; int same = 0;
  if (GetFileSizeEx(h, &sz) && sz.QuadPart == size) {
    BYTE *buf = (BYTE *)HeapAlloc(GetProcessHeap(), 0, size ? size : 1); DWORD rd = 0;
    if (buf && ReadFile(h, buf, size, &rd, NULL) && rd == size) same = memcmp(buf, data, size) == 0;
    if (buf) HeapFree(GetProcessHeap(), 0, buf);
  }
  CloseHandle(h); return same;
}

/* write to a temp file first, then replace: a crash never leaves a half-written game */
static int writeAtomic(const wchar_t *path, const BYTE *data, DWORD size) {
  wchar_t tmp[MAX_PATH + 8]; if (wcslen(path) > MAX_PATH) return 0;
  swprintf(tmp, MAX_PATH + 8, L"%ls.new", path);
  HANDLE h = CreateFileW(tmp, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
  if (h == INVALID_HANDLE_VALUE) return 0;
  DWORD wr = 0; BOOL ok = WriteFile(h, data, size, &wr, NULL) && wr == size; ok = FlushFileBuffers(h) && ok; CloseHandle(h);
  if (!ok) { DeleteFileW(tmp); return 0; }
  if (!MoveFileExW(tmp, path, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH)) { DeleteFileW(tmp); return 0; }
  return 1;
}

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

/* C:\Users\Имя\...\index.html -> file:///C:/Users/%D0%98.../index.html (works with any user name) */
static void fileUrl(const wchar_t *path, wchar_t *out, size_t cap) {
  char u8[MAX_PATH * 4]; int n = WideCharToMultiByte(CP_UTF8, 0, path, -1, u8, sizeof u8, NULL, NULL);
  size_t o = 0; const wchar_t *pre = L"file:///"; while (*pre && o + 1 < cap) out[o++] = *pre++;
  static const char *hex = "0123456789ABCDEF";
  for (int i = 0; n > 0 && u8[i] && o + 4 < cap; i++) {
    unsigned char c = (unsigned char)u8[i];
    if (c == '\\') out[o++] = L'/';
    else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~' || c == '/' || c == ':') out[o++] = c;
    else { out[o++] = L'%'; out[o++] = hex[c >> 4]; out[o++] = hex[c & 15]; }
  }
  out[o] = 0;
}

static void fail(const wchar_t *msg) { MessageBoxW(NULL, msg, TITLE, MB_OK | MB_ICONWARNING); }

int WINAPI wWinMain(HINSTANCE hi, HINSTANCE prev, PWSTR cmd, int show) {
  (void)prev; (void)show;
  int selftest = cmd && wcsstr(cmd, L"--selftest") != NULL;
  HRSRC rs = FindResourceW(hi, L"GAME", (LPCWSTR)RT_RCDATA); HGLOBAL rg = rs ? LoadResource(hi, rs) : NULL;
  const BYTE *data = rg ? (const BYTE *)LockResource(rg) : NULL; DWORD size = rs ? SizeofResource(hi, rs) : 0;
  if (!data || size < 1000) { if (!selftest) fail(L"\x0424\x0430\x0439\x043B \x0438\x0433\x0440\x044B \x043F\x043E\x0432\x0440\x0435\x0436\x0434\x0451\x043D. \x0421\x043A\x0430\x0447\x0430\x0439 exe \x0437\x0430\x043D\x043E\x0432\x043E."); return 3; } /* Файл игры повреждён. Скачай exe заново. */

  PWSTR base = NULL; if (SHGetKnownFolderPath(&FOLDERID_LocalAppData, 0, NULL, &base) != S_OK || !base) return 4;
  wchar_t root[MAX_PATH], game[MAX_PATH], prof[MAX_PATH], html[MAX_PATH];
  swprintf(root, MAX_PATH, L"%ls\\%ls", base, APPDIR); CoTaskMemFree(base);
  swprintf(game, MAX_PATH, L"%ls\\game", root); swprintf(prof, MAX_PATH, L"%ls\\profile", root); swprintf(html, MAX_PATH, L"%ls\\index.html", game);
  CreateDirectoryW(root, NULL); CreateDirectoryW(game, NULL); CreateDirectoryW(prof, NULL);
  if (!sameFile(html, data, size) && !writeAtomic(html, data, size)) {
    if (!selftest) fail(L"\x041D\x0435 \x043F\x043E\x043B\x0443\x0447\x0438\x043B\x043E\x0441\x044C \x0437\x0430\x043F\x0438\x0441\x0430\x0442\x044C \x0444\x0430\x0439\x043B\x044B \x0438\x0433\x0440\x044B \x0432 AppData."); return 5; } /* Не получилось записать файлы игры в AppData. */

  wchar_t url[MAX_PATH * 12]; fileUrl(html, url, sizeof url / sizeof url[0]);
  wchar_t br[MAX_PATH] = { 0 }; int haveBr = findBrowser(br);

  if (selftest) { /* used by the automatic build check */
    wchar_t rep[MAX_PATH]; DWORD n = GetTempPathW(MAX_PATH, rep); if (!n || n > MAX_PATH - 32) return 6;
    wcscat(rep, L"patsany-selftest.txt");
    FILE *f = _wfopen(rep, L"w, ccs=UTF-8"); if (f) { fwprintf(f, L"size=%lu\nhtml=%ls\nurl=%ls\nbrowser=%ls\n", (unsigned long)size, html, url, haveBr ? br : L"(none)"); fclose(f); }
    return exists(html) && haveBr ? 0 : 2;
  }
  if (!haveBr) { /* no Edge/Chrome: open in the default browser */
    ShellExecuteW(NULL, L"open", html, NULL, NULL, SW_SHOWNORMAL); return 0;
  }
  wchar_t args[MAX_PATH * 16];
  swprintf(args, sizeof args / sizeof args[0],
    L"--app=\"%ls\" --user-data-dir=\"%ls\" --no-first-run --autoplay-policy=no-user-gesture-required --no-default-browser-check --disable-sync --disable-background-networking "
    L"--disable-component-update --no-pings --disable-features=Translate,msEdgeSidebarV2,msUndersideButton --autoplay-policy=no-user-gesture-required "
    L"--start-maximized --window-size=1280,760", url, prof);
  HINSTANCE r = ShellExecuteW(NULL, L"open", br, args, game, SW_SHOWMAXIMIZED);
  if ((INT_PTR)r <= 32) { ShellExecuteW(NULL, L"open", html, NULL, NULL, SW_SHOWNORMAL); }
  return 0;
}
