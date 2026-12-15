#define UNICODE
#define _UNICODE
#include <windows.h>
#include <urlmon.h>
#include <wininet.h>
#include <shellapi.h>
#include <stdio.h>
#include <wchar.h>

static void say(const wchar_t *t) {
    DWORD w; HANDLE h = GetStdHandle(STD_OUTPUT_HANDLE);
    WriteConsoleW(h, t, (DWORD)wcslen(t), &w, NULL);
    WriteConsoleW(h, L"\r\n", 2, &w, NULL);
}
static DWORD run(wchar_t *cmd) {
    STARTUPINFOW si; PROCESS_INFORMATION pi; DWORD code = 1;
    ZeroMemory(&si, sizeof si); si.cb = sizeof si; si.dwFlags = STARTF_USESHOWWINDOW; si.wShowWindow = SW_HIDE;
    if (!CreateProcessW(NULL, cmd, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) return 9999;
    WaitForSingleObject(pi.hProcess, INFINITE);
    GetExitCodeProcess(pi.hProcess, &code);
    CloseHandle(pi.hProcess); CloseHandle(pi.hThread);
    return code;
}
static LONGLONG fsize(const wchar_t *p) {
    WIN32_FILE_ATTRIBUTE_DATA a;
    if (!GetFileAttributesExW(p, GetFileExInfoStandard, &a)) return -1;
    return ((LONGLONG)a.nFileSizeHigh << 32) | a.nFileSizeLow;
}

int wmain(void) {
    wchar_t me[MAX_PATH], dir[MAX_PATH], tmp[MAX_PATH], zip[MAX_PATH], ex[MAX_PATH], src[MAX_PATH], cmd[4096], chk[MAX_PATH], url[512];
    SetConsoleTitleW(L"Флешка мастера");
    GetModuleFileNameW(NULL, me, MAX_PATH);
    wcscpy(dir, me); wchar_t *s = wcsrchr(dir, L'\\'); if (s) *s = 0;

    say(L"");
    say(L"  ФЛЕШКА МАСТЕРА");
    say(L"  Беру самую свежую версию из интернета (GitHub)...");

    GetTempPathW(MAX_PATH, tmp);
    wcscat(tmp, L"fleshka-mastera-upd");
    swprintf(cmd, 4096, L"cmd.exe /c rd /s /q \"%ls\"", tmp); run(cmd);
    CreateDirectoryW(tmp, NULL);
    swprintf(zip, MAX_PATH, L"%ls\\kit.zip", tmp);
    swprintf(ex, MAX_PATH, L"%ls\\x", tmp);
    CreateDirectoryW(ex, NULL);
    swprintf(url, 512, L"https://codeload.github.com/Yompix/yompix.github.io/zip/refs/heads/master-usb?t=%lu", GetTickCount());

    int ok = 0;
    if (URLDownloadToFileW(NULL, url, zip, 0, NULL) == S_OK && fsize(zip) > 20000) {
        swprintf(cmd, 4096, L"tar.exe -xf \"%ls\" -C \"%ls\"", zip, ex);
        if (run(cmd) == 0) {
            swprintf(src, MAX_PATH, L"%ls\\yompix.github.io-master-usb", ex);
            swprintf(chk, MAX_PATH, L"%ls\\ПРОВЕРИТЬ_ПК.cmd", src);
            if (fsize(chk) > 0) {
                swprintf(cmd, 4096, L"robocopy.exe \"%ls\" \"%ls\" /E /R:2 /W:1 /NP /NFL /NDL /NJH /NJS /XF Fleshka-Mastera.exe README.md", src, dir);
                DWORD rc = run(cmd);
                swprintf(chk, MAX_PATH, L"%ls\\ПРОВЕРИТЬ_ПК.cmd", dir);
                if (rc < 8 && fsize(chk) > 0) ok = 1;
            }
        }
    }
    swprintf(cmd, 4096, L"cmd.exe /c rd /s /q \"%ls\"", tmp); run(cmd);

    swprintf(chk, MAX_PATH, L"%ls\\ПРОВЕРИТЬ_ПК.cmd", dir);
    if (ok) say(L"  Готово: на флешке самая свежая версия.");
    else if (fsize(chk) > 0) say(L"  Интернета нет или GitHub не ответил. Запускаю то, что уже есть на флешке.");
    else {
        say(L"  Не получилось скачать, а на флешке программы ещё нет.");
        say(L"  Подключи интернет и запусти Fleshka-Mastera.exe ещё раз.");
        say(L""); say(L"  Нажми Enter, чтобы закрыть.");
        getwchar(); return 1;
    }
    Sleep(1500);
    swprintf(cmd, 4096, L"/c \"\"%ls\"\"", chk);
    ShellExecuteW(NULL, L"open", L"cmd.exe", cmd, dir, SW_SHOWNORMAL);
    return 0;
}
