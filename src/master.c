// Флешка мастера — окно программы. Вся проверенная логика ремонта работает внутри
// (скрытый PowerShell с MK_GUI=1), окно показывает текст, кнопки и вопросы.
#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#define _WIN32_WINNT 0x0601
#include <windows.h>
#include <windowsx.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>
#include <wctype.h>
#include <urlmon.h>

// ---------- GDI+ (плоский API) для сглаженных скруглений ----------
typedef struct { UINT32 GdiplusVersion; void *cb; BOOL noThread; BOOL noCodecs; } GpInput;
int WINAPI GdiplusStartup(ULONG_PTR *, const GpInput *, void *);
int WINAPI GdipCreateFromHDC(HDC, void **);
int WINAPI GdipDeleteGraphics(void *);
int WINAPI GdipSetSmoothingMode(void *, int);
int WINAPI GdipSetPixelOffsetMode(void *, int);
int WINAPI GdipCreateSolidFill(DWORD, void **);
int WINAPI GdipDeleteBrush(void *);
int WINAPI GdipCreatePath(int, void **);
int WINAPI GdipDeletePath(void *);
int WINAPI GdipAddPathArc(void *, float, float, float, float, float, float);
int WINAPI GdipClosePathFigure(void *);
int WINAPI GdipFillPath(void *, void *, void *);
int WINAPI GdipDrawPath(void *, void *, void *);
int WINAPI GdipCreatePen1(DWORD, float, int, void **);
int WINAPI GdipDeletePen(void *);
int WINAPI GdipFillEllipse(void *, void *, float, float, float, float);
int WINAPI GdipCreateLineBrushI(const POINT *, const POINT *, DWORD, DWORD, int, void **);

#define RGBA(r,g,b) (0xFF000000u | ((DWORD)(r) << 16) | ((DWORD)(g) << 8) | (DWORD)(b))
static DWORD argbOf(COLORREF c) { return RGBA(GetRValue(c), GetGValue(c), GetBValue(c)); }

static void *gpBegin(HDC dc) { void *g = NULL; GdipCreateFromHDC(dc, &g); GdipSetSmoothingMode(g, 4); GdipSetPixelOffsetMode(g, 4); return g; }
static void *roundPath(float x, float y, float w, float h, float r) {
    void *p = NULL; GdipCreatePath(0, &p);
    if (r * 2 > h) r = h / 2; if (r * 2 > w) r = w / 2;
    float d = r * 2;
    GdipAddPathArc(p, x, y, d, d, 180, 90);
    GdipAddPathArc(p, x + w - d, y, d, d, 270, 90);
    GdipAddPathArc(p, x + w - d, y + h - d, d, d, 0, 90);
    GdipAddPathArc(p, x, y + h - d, d, d, 90, 90);
    GdipClosePathFigure(p);
    return p;
}
static void fillRound(HDC dc, RECT r, int rad, COLORREF c) {
    void *g = gpBegin(dc), *b = NULL, *p = roundPath((float)r.left, (float)r.top, (float)(r.right - r.left), (float)(r.bottom - r.top), (float)rad);
    GdipCreateSolidFill(argbOf(c), &b); GdipFillPath(g, b, p);
    GdipDeleteBrush(b); GdipDeletePath(p); GdipDeleteGraphics(g);
}
static void strokeRound(HDC dc, RECT r, int rad, COLORREF c, float w) {
    void *g = gpBegin(dc), *pen = NULL, *p = roundPath(r.left + w / 2, r.top + w / 2, (float)(r.right - r.left) - w, (float)(r.bottom - r.top) - w, (float)rad);
    GdipCreatePen1(argbOf(c), w, 2, &pen); GdipDrawPath(g, pen, p);
    GdipDeletePen(pen); GdipDeletePath(p); GdipDeleteGraphics(g);
}
static void gradRound(HDC dc, RECT r, int rad, COLORREF c1, COLORREF c2) {
    POINT a = { r.left, r.top }, z = { r.right, r.bottom };
    void *g = gpBegin(dc), *b = NULL, *p = roundPath((float)r.left, (float)r.top, (float)(r.right - r.left), (float)(r.bottom - r.top), (float)rad);
    GdipCreateLineBrushI(&a, &z, argbOf(c1), argbOf(c2), 0, &b); GdipFillPath(g, b, p);
    GdipDeleteBrush(b); GdipDeletePath(p); GdipDeleteGraphics(g);
}
static void fillCircle(HDC dc, int x, int y, int d, COLORREF c) {
    void *g = gpBegin(dc), *b = NULL; GdipCreateSolidFill(argbOf(c), &b);
    GdipFillEllipse(g, b, (float)x, (float)y, (float)d, (float)d); GdipDeleteBrush(b); GdipDeleteGraphics(g);
}

// ---------- цвета ----------
#define C_BG      RGB(15, 17, 23)
#define C_HEAD    RGB(21, 24, 36)
#define C_CARD    RGB(27, 31, 43)
#define C_CARDH   RGB(36, 42, 58)
#define C_LINE    RGB(42, 47, 62)
#define C_TEXT    RGB(229, 231, 235)
#define C_SOFT    RGB(156, 163, 175)
#define C_DIM     RGB(107, 114, 128)
#define C_ACC1    RGB(139, 92, 246)
#define C_ACC2    RGB(6, 182, 212)
#define C_GOOD    RGB(74, 222, 128)
#define C_GOODBG  RGB(22, 101, 52)
#define C_WARN    RGB(251, 191, 36)
#define C_WARNBG  RGB(146, 64, 14)

static COLORREF conColor(const wchar_t *n, COLORREF def) {
    static const struct { const wchar_t *n; COLORREF c; } t[] = {
        {L"Black", RGB(17,19,24)}, {L"DarkBlue", RGB(37,99,235)}, {L"DarkGreen", RGB(22,163,74)}, {L"DarkCyan", RGB(8,145,178)},
        {L"DarkRed", RGB(220,38,38)}, {L"DarkMagenta", RGB(139,92,246)}, {L"DarkYellow", RGB(217,119,6)}, {L"Gray", RGB(160,166,180)},
        {L"DarkGray", RGB(107,114,128)}, {L"Blue", RGB(96,165,250)}, {L"Green", RGB(74,222,128)}, {L"Cyan", RGB(103,232,249)},
        {L"Red", RGB(248,113,113)}, {L"Magenta", RGB(192,132,252)}, {L"Yellow", RGB(250,204,21)}, {L"White", RGB(243,244,246)} };
    if (!n || !*n) return def;
    for (int i = 0; i < 16; i++) if (!_wcsicmp(n, t[i].n)) return t[i].c;
    return def;
}

// ---------- содержимое ----------
enum { T_SECTION = 1, T_ITEM, T_SAY, T_INFO, T_GOOD, T_BAD, T_BIG, T_TEXT, T_RAW, T_ANSWER, T_PROG, T_RES, T_FIX };
typedef struct { wchar_t *t; COLORREF fg; COLORREF bg; int hasBg; } Seg;
typedef struct { int type; wchar_t *a, *b, *c; COLORREF col; int flag; Seg *seg; int nseg, cseg; RECT rc; int v, mx; } Block;
static Block *blk; static int nblk, cblk;
static int openText = -1, liveRaw = -1, progIdx = -1;
static RECT *grp; static int ngrp, cgrp;          // карточки, в которые собраны строки текста
static int progV, progM; static wchar_t progLabel[256], updNote[160];
static int relayPending, startMode, haveIcons;
// ---- своё окно: меню слева и главный экран рисует сама программа ----
static int screen = 1, sideW, hoverNav = -1, activeNav = -1, initRunning, pendingNav = -1, hoverHot = -1;
typedef struct { const wchar_t *label, *icon, *action, *hint; } Nav;
static const Nav nav[] = {
    { L"Главная", L"\xE80F", NULL, NULL },
    { L"Проверка и ускорение", L"\xE945", L"check", L"найдёт, что тормозит" },
    { L"Замер: было / стало", L"\xE916", L"zamer", L"насколько стал быстрее" },
    { L"Что внутри ПК", L"\xE950", L"hw", L"память, плата, диски" },
    { L"Мигает экран", L"\xE7F4", L"ekran", L"найдёт причину" },
    { L"Флешка", L"\xE88E", L"stick", L"всё ли скачано" },
    { L"Апгрейд", L"\xE719", L"upgrade", L"что докупить, цены" },
    { L"Диски", L"\xEDA2", L"disks", L"перенос, буквы, порядок" },
    { L"Убрать рекламу", L"\xEA18", L"light", L"и лишние приложения" },
    { L"Вернуть как было", L"\xE7A7", L"undo", L"откат любого шага" },
    { L"Драйверы и программы", L"\xE896", L"install", L"после установки Windows" } };
#define NNAV ((int)(sizeof nav / sizeof nav[0]))
static RECT navR[16];
typedef struct { RECT r; int nav; } Hot;
static Hot hot[16]; static int nhot;
static wchar_t pcWin[160], pcCpu[160], pcRam[80], pcDisk[80]; static int pcRamPct, pcDiskPct;

enum { M_BUSY, M_ASK, M_ASK3, M_ASKT, M_CHOOSE, M_PAUSE, M_INPUT, M_DONE, M_CHECK };
static int mode = M_BUSY;
static wchar_t prompt[2048], subTitle[512], pcLine[512], stickText[256];
static int stickState; // 0 нет, 1 ок, 2 предупреждение
typedef struct { RECT r; wchar_t label[64]; char reply[16]; int style; } Btn;
static Btn btn[4]; static int nbtn;
static ULONGLONG asktEnd; static int closeAsked, lastPauseClose;

static HWND hwnd, hEdit; static WNDPROC editOld;
static HANDLE hInW, hProc; static int engineAlive;
static int dpi = 96, W, H, headH, barH, scrollY, contentH, hover = -1, hoverTile = -1, anim;
static HFONT fTitle, fSub, fBody, fBold, fSmall, fMono, fKey, fBtn, fSect, fBig, fIcon, fIconBig, fHero;
static HBRUSH brEdit;
#define S(x) MulDiv((x), dpi, 96)
#define WM_APP_LINE (WM_APP + 1)
#define WM_APP_EXIT (WM_APP + 2)
#define WM_APP_READY (WM_APP + 3)
#define WM_APP_UPD (WM_APP + 4)
static wchar_t home[MAX_PATH];   // корень флешки, где лежит папка MASTER
static int tempHome, updating;
static int startEngine(const wchar_t *script, const wchar_t *args);

static wchar_t *wdup(const wchar_t *s) { size_t n = wcslen(s ? s : L"") + 1; wchar_t *r = malloc(n * sizeof(wchar_t)); memcpy(r, s ? s : L"", n * sizeof(wchar_t)); return r; }
static Block *addBlock(int type) {
    if (nblk == cblk) { cblk = cblk ? cblk * 2 : 64; blk = realloc(blk, cblk * sizeof(Block)); }
    Block *b = &blk[nblk++]; memset(b, 0, sizeof(*b)); b->type = type; return b;
}
static void freeBlock(Block *b) { free(b->a); free(b->b); free(b->c); for (int i = 0; i < b->nseg; i++) free(b->seg[i].t); free(b->seg); }
static void clearAll(void) { for (int i = 0; i < nblk; i++) freeBlock(&blk[i]); nblk = 0; openText = liveRaw = progIdx = -1; progM = 0; scrollY = 0; }
static void addSeg(Block *b, const wchar_t *t, COLORREF fg, COLORREF bg, int hasBg) {
    if (!*t) return;
    if (b->nseg == b->cseg) { b->cseg = b->cseg ? b->cseg * 2 : 4; b->seg = realloc(b->seg, b->cseg * sizeof(Seg)); }
    Seg *s = &b->seg[b->nseg++]; s->t = wdup(t); s->fg = fg; s->bg = bg; s->hasBg = hasBg;
}

static HFONT mkFont(int px, int weight, const wchar_t *face) {
    return CreateFontW(-S(px), 0, 0, 0, weight, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, face);
}
static int CALLBACK fontHit(const LOGFONTW *lf, const TEXTMETRICW *tm, DWORD t, LPARAM p) { (void)lf; (void)tm; (void)t; *(int *)p = 1; return 0; }
static int fontExists(const wchar_t *face) {
    LOGFONTW lf; memset(&lf, 0, sizeof lf); lf.lfCharSet = DEFAULT_CHARSET; lstrcpynW(lf.lfFaceName, face, LF_FACESIZE);
    int hit = 0; HDC dc = GetDC(NULL); EnumFontFamiliesExW(dc, &lf, fontHit, (LPARAM)&hit, 0); ReleaseDC(NULL, dc); return hit;
}
static void makeFonts(void) {
    HFONT all[] = { fTitle, fSub, fBody, fBold, fSmall, fMono, fKey, fBtn, fSect, fBig, fIcon, fIconBig, fHero };
    for (int i = 0; i < 13; i++) if (all[i]) DeleteObject(all[i]);
    const wchar_t *ic = fontExists(L"Segoe Fluent Icons") ? L"Segoe Fluent Icons" : fontExists(L"Segoe MDL2 Assets") ? L"Segoe MDL2 Assets" : NULL;
    haveIcons = ic != NULL; fIcon = mkFont(20, 400, ic ? ic : L"Segoe UI"); fIconBig = mkFont(28, 400, ic ? ic : L"Segoe UI");
    fHero = mkFont(19, 700, L"Segoe UI");
    fTitle = mkFont(22, 600, L"Segoe UI"); fSub = mkFont(14, 400, L"Segoe UI"); fBody = mkFont(15, 400, L"Segoe UI");
    fBold = mkFont(15, 600, L"Segoe UI"); fSmall = mkFont(13, 400, L"Segoe UI"); fMono = mkFont(14, 400, L"Consolas");
    fKey = mkFont(16, 700, L"Segoe UI"); fBtn = mkFont(15, 600, L"Segoe UI"); fSect = mkFont(12, 700, L"Segoe UI"); fBig = mkFont(17, 700, L"Segoe UI");
    if (hEdit) SendMessageW(hEdit, WM_SETFONT, (WPARAM)fBody, TRUE);
}

// ---------- связь с движком ----------
static void sendReply(const char *utf8) {
    if (!engineAlive || !hInW) return;
    char buf[2100]; DWORD w; size_t n = strlen(utf8); if (n > 2000) n = 2000;
    memcpy(buf, utf8, n); buf[n] = '\r'; buf[n + 1] = '\n';
    WriteFile(hInW, buf, (DWORD)(n + 2), &w, NULL);
}
static void layoutBar(void);
static void setBusy(void) { SetTimer(hwnd, 1, 30, NULL); mode = M_BUSY; nbtn = 0; prompt[0] = 0; ShowWindow(hEdit, SW_HIDE); SetFocus(hwnd); layoutBar(); InvalidateRect(hwnd, NULL, FALSE); }
static void addAnswer(const wchar_t *q, const wchar_t *a) { Block *b = addBlock(T_ANSWER); b->a = wdup(q); b->b = wdup(a); }
static void answer(int i) {
    if (i < 0 || i >= nbtn) return;
    if (mode == M_DONE) { if (btn[i].reply[0] == 'x') DestroyWindow(hwnd); else { screen = 0; activeNav = -1; clearAll(); layoutBar(); InvalidateRect(hwnd, NULL, FALSE); } return; }
    if (mode == M_CHECK) {
        char u[256] = ""; int cnt = 0;
        if (btn[i].reply[0] != '0') for (int k = 0; k < nblk; k++) if (blk[k].type == T_FIX && blk[k].flag) { char t[16]; wsprintfA(t, cnt ? ",%d" : "%d", blk[k].v); if (strlen(u) < 240) lstrcatA(u, t); cnt++; }
        if (!cnt) lstrcpyA(u, "0");
        wchar_t a[64]; if (cnt) wsprintfW(a, L"Исправляю: %d", cnt); else lstrcpyW(a, L"Ничего не меняю");
        for (int k = 0; k < nblk; k++) if (blk[k].type == T_FIX) blk[k].mx = 1;   // список больше не нажимается
        addAnswer(L"Что исправить", a); sendReply(u); setBusy(); return;
    }
    if (mode == M_ASK || mode == M_ASK3 || mode == M_ASKT) addAnswer(prompt, btn[i].label);
    if (mode == M_PAUSE) lastPauseClose = (wcsstr(btn[i].label, L"акрыть") != NULL);
    if (mode == M_INPUT) {
        wchar_t w[1024]; char u[2048]; GetWindowTextW(hEdit, w, 1024);
        WideCharToMultiByte(CP_UTF8, 0, w, -1, u, sizeof u, NULL, NULL);
        if (*w) addAnswer(prompt, w);
        SetWindowTextW(hEdit, L""); sendReply(u);
    } else sendReply(btn[i].reply);
    setBusy();
}
static void answerKey(const wchar_t *key) {
    char u[64]; WideCharToMultiByte(CP_UTF8, 0, key, -1, u, sizeof u, NULL, NULL);
    SetWindowTextW(hEdit, L""); sendReply(u); setBusy();
}
static void addBtn(const wchar_t *label, const char *reply, int style) {
    if (nbtn >= 4) return; Btn *b = &btn[nbtn++]; lstrcpynW(b->label, label, 64); lstrcpynA(b->reply, reply, 16); b->style = style;
}

static void splitFields(wchar_t *s, wchar_t **f, int max, int *n) {
    *n = 0; wchar_t *p = s;
    while (*n < max) { f[(*n)++] = p; wchar_t *t = wcschr(p, L'\t'); if (!t) break; *t = 0; p = t + 1; }
    for (int i = 0; i < *n; i++) for (wchar_t *q = f[i]; *q; q++) if (*q == 0x1E) *q = L'\n';
}
static void textLine(const wchar_t *fg, const wchar_t *bg, int nn, wchar_t *t) {
    // строки внутри текста (перевод строки) — отдельные блоки
    wchar_t *p = t;
    for (;;) {
        wchar_t *e = wcschr(p, L'\n'); if (e) *e = 0;
        if (openText < 0) { addBlock(T_TEXT); openText = nblk - 1; }
        addSeg(&blk[openText], p, conColor(fg, C_TEXT), conColor(bg, 0), bg && *bg);
        if (!e) break;
        openText = -1; p = e + 1;
    }
    if (!nn) openText = -1;
}
static void handleProto(wchar_t *line) {
    wchar_t *f[8] = { 0 }; int n; splitFields(line, f, 8, &n);
    const wchar_t *k = f[0];
    #define F(i) ((i) < n ? f[i] : L"")
    if (wcscmp(k, L"TEXT") && wcscmp(k, L"CR")) openText = -1;
    liveRaw = -1;
    if (!wcscmp(k, L"CLEAR")) clearAll();
    else if (!wcscmp(k, L"BANNER")) { lstrcpynW(subTitle, F(1), 512); if (*F(2)) lstrcpynW(pcLine, F(2), 512); }
    else if (!wcscmp(k, L"STICK")) { stickState = !wcscmp(F(1), L"ok") ? 1 : 2; lstrcpynW(stickText, F(2), 256); }
    else if (!wcscmp(k, L"SECTION")) { Block *b = addBlock(T_SECTION); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"ITEM")) { Block *b = addBlock(T_ITEM); b->a = wdup(F(1)); b->b = wdup(F(2)); b->c = wdup(F(4)); b->flag = !wcscmp(F(3), L"Green") ? 1 : !wcscmp(F(3), L"DarkGray") ? 2 : 0; }
    else if (!wcscmp(k, L"PROGRESS")) {
        int v = _wtoi(F(1)), mx = _wtoi(F(2)); if (mx <= 0) mx = 1; if (v > mx) v = mx;
        Block *b = progIdx >= 0 && progIdx < nblk && blk[progIdx].type == T_PROG ? &blk[progIdx] : NULL;
        if (!b) { b = addBlock(T_PROG); progIdx = nblk - 1; }
        free(b->a); b->a = wdup(F(3)); b->v = v; b->mx = mx;
        progV = v; progM = v < mx ? mx : 0; lstrcpynW(progLabel, F(3), 256);
        if (v >= mx) progIdx = -1;
    }
    else if (!wcscmp(k, L"SAY")) { Block *b = addBlock(T_SAY); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"INFO")) {
        Block *b = addBlock(T_INFO); b->a = wdup(F(1));
        const wchar_t *c = wcsstr(b->a, L": ");   // «Память: 8 ГБ» — показываю строкой таблицы
        if (c && c - b->a >= 2 && c - b->a <= 26 && c[2] && !wcschr(b->a, L'\n')) {
            int ok = 1; for (const wchar_t *q = b->a; q < c; q++) if (*q == L'.' || *q == L'!' || *q == L'?') ok = 0;
            if (ok) { b->flag = 1; b->b = malloc((c - b->a + 1) * sizeof(wchar_t)); lstrcpynW(b->b, b->a, (int)(c - b->a) + 1); b->c = wdup(c + 2); }
        }
    }
    else if (!wcscmp(k, L"RESULT")) { Block *b = addBlock(T_RES); b->v = _wtoi(F(1)); b->a = wdup(F(2)); }
    else if (!wcscmp(k, L"FIX")) { Block *b = addBlock(T_FIX); b->v = _wtoi(F(1)); b->a = wdup(F(2)); b->c = wdup(F(3)); b->flag = 1; }
    else if (!wcscmp(k, L"GOOD")) { Block *b = addBlock(T_GOOD); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"BAD")) { Block *b = addBlock(T_BAD); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"BIG")) { Block *b = addBlock(T_BIG); b->a = wdup(F(1)); b->col = conColor(F(2), C_ACC1); }
    else if (!wcscmp(k, L"TEXT")) textLine(F(1), F(2), !wcscmp(F(3), L"1"), (wchar_t *)F(4));
    else if (!wcscmp(k, L"CR")) { if (openText >= 0) { Block *b = &blk[openText]; for (int i = 0; i < b->nseg; i++) free(b->seg[i].t); b->nseg = 0; } }
    else {
        int m = -1;
        if (!wcscmp(k, L"ASK")) { m = M_ASK; nbtn = 0; addBtn(L"Да", "д", 1); addBtn(L"Нет", "н", 0); }
        else if (!wcscmp(k, L"ASK3")) { m = M_ASK3; nbtn = 0; addBtn(L"Да", "1", 1); addBtn(L"Нет", "2", 0); addBtn(L"Не знаю", "3", 0); }
        else if (!wcscmp(k, L"ASKT")) { m = M_ASKT; nbtn = 0; addBtn(L"Да, нормально", "д", 1); addBtn(L"Нет, верни", "н", 0); asktEnd = GetTickCount64() + (ULONGLONG)(_wtoi(F(2)) > 0 ? _wtoi(F(2)) : 15) * 1000; }
        else if (!wcscmp(k, L"CHOOSE")) { m = M_CHOOSE; nbtn = 0; }
        else if (!wcscmp(k, L"PAUSE")) { m = M_PAUSE; nbtn = 0; addBtn(*F(1) ? F(1) : L"Дальше", "", 1); }
        else if (!wcscmp(k, L"INPUT")) { m = M_INPUT; nbtn = 0; addBtn(L"Готово", "", 1); }
        else if (!wcscmp(k, L"CHECKLIST")) { m = M_CHECK; nbtn = 0; addBtn(L"Сделать отмеченное", "", 1); addBtn(L"Ничего не менять", "0", 0); }
        if (m < 0) return;
        mode = m;
        if (m == M_CHOOSE) lstrcpynW(prompt, L"Выбери, что сделать", 2048); else if (m == M_PAUSE) lstrcpynW(prompt, F(2), 2048); else lstrcpynW(prompt, F(1), 2048);
        if (closeAsked) {
            if (m == M_ASKT) { sendReply("н"); setBusy(); return; }   // сначала вернуть экран как было
            CloseHandle(hInW); hInW = NULL; DestroyWindow(hwnd); return;
        }
        layoutBar();
        if (m == M_INPUT) { ShowWindow(hEdit, SW_SHOW); SetFocus(hEdit); } else { ShowWindow(hEdit, SW_HIDE); SetFocus(hwnd); }
        if (m == M_ASKT) SetTimer(hwnd, 1, 30, NULL);
    }
}
static void handleRaw(const char *bytes, int part) {
    if (!strncmp(bytes, "#< CLIXML", 9) || !strncmp(bytes, "<Objs ", 6)) return;
    int n = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, bytes, -1, NULL, 0); UINT cp = CP_UTF8;
    if (n <= 0) { cp = CP_OEMCP; n = MultiByteToWideChar(cp, 0, bytes, -1, NULL, 0); }
    wchar_t *w = malloc((n + 1) * sizeof(wchar_t)); MultiByteToWideChar(cp, cp == CP_UTF8 ? MB_ERR_INVALID_CHARS : 0, bytes, -1, w, n); w[n] = 0;
    for (wchar_t *q = w; *q; q++) if (*q == L'\t') *q = L' ';
    openText = -1;
    if (liveRaw < 0) { if (!*w && part) { free(w); return; } addBlock(T_RAW); liveRaw = nblk - 1; }
    free(blk[liveRaw].a); blk[liveRaw].a = w;
    if (!part) liveRaw = -1;
}

// ---------- значки плиток ----------
static const wchar_t *tileIcon(const wchar_t *key, const wchar_t *title) {
    wchar_t t[256]; lstrcpynW(t, title ? title : L"", 256); CharLowerW(t);
    static const struct { const wchar_t *w; const wchar_t *g; } m[] = {
        { L"ускор", L"\xE945" }, { L"провер", L"\xE9D9" }, { L"замер", L"\xE916" }, { L"внутри", L"\xE950" },
        { L"мига", L"\xE7F4" }, { L"экран", L"\xE7F4" }, { L"флешк", L"\xE88E" }, { L"апгрейд", L"\xE719" }, { L"докуп", L"\xE719" },
        { L"диск", L"\xEDA2" }, { L"реклам", L"\xEA18" }, { L"вернуть", L"\xE7A7" }, { L"откат", L"\xE7A7" },
        { L"драйвер", L"\xE896" }, { L"программ", L"\xE896" }, { L"windows", L"\xE770" }, { L"скорост", L"\xEC4A" },
        { L"перенес", L"\xE8DE" }, { L"букв", L"\xE8D2" }, { L"памят", L"\xE950" }, { L"батаре", L"\xE83F" },
        { L"выход", L"\xE7E8" }, { L"назад", L"\xE72B" }, { L"отмена", L"\xE711" } };
    for (size_t i = 0; i < sizeof m / sizeof m[0]; i++) if (wcsstr(t, m[i].w)) return m[i].g;
    if (key && !wcscmp(key, L"0")) return L"\xE7E8";
    return L"\xE713";
}

// ---------- раскладка ----------
static int textH(HDC dc, HFONT f, const wchar_t *t, int w) {
    RECT r = { 0, 0, w, 0 }; SelectObject(dc, f);
    DrawTextW(dc, *t ? t : L" ", -1, &r, DT_WORDBREAK | DT_CALCRECT | DT_NOPREFIX | DT_EDITCONTROL);
    return r.bottom;
}
static void layoutBar(void) {
    HDC dc = GetDC(hwnd);
    int pad = S(28), bh = S(44), x = W - pad;
    if (screen == 0) { barH = 0; ShowWindow(hEdit, SW_HIDE); ReleaseDC(hwnd, dc); return; }
    SelectObject(dc, fBtn);
    for (int i = nbtn - 1; i >= 0; i--) {
        SIZE sz; GetTextExtentPoint32W(dc, btn[i].label, lstrlenW(btn[i].label), &sz);
        int bw = sz.cx + S(44); if (bw < S(110)) bw = S(110);
        btn[i].r.right = x; btn[i].r.left = x - bw; x -= bw + S(10);
    }
    int textW = x - sideW - pad - S(10); if (mode == M_INPUT) textW = (W - sideW - 2 * pad) / 2 - S(10);
    int th = 0;
    if (mode == M_BUSY) barH = S(58);
    else {
        th = textH(dc, fBold, prompt, textW > S(100) ? textW : S(100));
        if (mode == M_ASKT) th += S(22);
        barH = th + S(40); if (barH < S(84)) barH = S(84);
        if (barH > H / 3) barH = H / 3;
    }
    int top = H - barH;
    for (int i = 0; i < nbtn; i++) { btn[i].r.top = top + (barH - bh) / 2; btn[i].r.bottom = btn[i].r.top + bh; }
    if (mode == M_INPUT && nbtn) {
        int ex = sideW + pad + textW + S(10), ew = btn[0].r.left - S(12) - ex;
        MoveWindow(hEdit, ex + S(12), top + (barH - S(24)) / 2, ew - S(24), S(24), TRUE);
    }
    ReleaseDC(hwnd, dc);
}
static int isLine(const Block *b, int inG) {
    if (b->type == T_TEXT && !b->nseg) return inG;   // пустая строка не открывает и не закрывает карточку
    if (b->type == T_RAW && (!b->a || !*b->a)) return inG;
    return b->type == T_INFO || b->type == T_GOOD || b->type == T_BAD || b->type == T_TEXT || b->type == T_RAW || b->type == T_RES || b->type == T_FIX;
}
static void addGrp(int x, int y1, int w, int y2) {
    if (ngrp == cgrp) { cgrp = cgrp ? cgrp * 2 : 32; grp = realloc(grp, cgrp * sizeof(RECT)); }
    RECT r = { x, y1, x + w, y2 }; grp[ngrp++] = r;
}
static void layout(HDC dc) {
    int pad = S(28), x0 = sideW + pad, w0 = W - sideW - 2 * pad, y = headH + S(16);
    int cols = w0 > S(900) ? 3 : w0 > S(560) ? 2 : 1, gap = S(12), tw = (w0 - gap * (cols - 1)) / cols, col = 0, th = S(76);
    int gx = S(18), inG = 0, gTop = 0;
    ngrp = 0;
    for (int i = 0; i < nblk; i++) {
        Block *b = &blk[i]; int h = 0, x = x0, bw = w0, w = w0;
        if (b->type != T_ITEM && col) { col = 0; y += th + gap; }
        int ln = isLine(b, inG);
        if (ln && !inG) { inG = 1; y += S(8); gTop = y; y += S(12); }
        if (!ln && inG) { inG = 0; y += S(12); addGrp(x0, gTop, w0, y); y += S(4); }
        if (inG) { x = x0 + gx; bw = w = w0 - 2 * gx; }
        switch (b->type) {
        case T_SECTION: y += S(18); h = S(26); break;
        case T_ITEM: {
            if (b->flag == 1) {   // главная плитка — на всю ширину
                if (col) { col = 0; y += th + gap; }
                b->rc.left = x0; b->rc.top = y; b->rc.right = x0 + w0; b->rc.bottom = y + S(92); y += S(92) + gap; continue;
            }
            x = x0 + col * (tw + gap); bw = tw;
            b->rc.left = x; b->rc.top = y; b->rc.right = x + bw; b->rc.bottom = y + th;
            if (++col >= cols) { col = 0; y += th + gap; }
            continue; }
        case T_PROG: y += S(8); h = S(66); break;
        case T_SAY: y += S(14); h = textH(dc, fBold, b->a, w - S(16)) + S(6); break;
        case T_INFO:
            if (b->flag == 1) { int kh = textH(dc, fBody, b->c, w - S(210)); h = (kh < S(22) ? S(22) : kh) + S(10); }
            else h = textH(dc, fBody, b->a, w - S(22)) + S(6);
            break;
        case T_RES: h = textH(dc, fBody, b->a, w - S(132)); if (h < S(26)) h = S(26); h += S(14); break;
        case T_FIX: h = textH(dc, fBold, b->a, w - S(60)) + (b->c && *b->c ? S(18) : 0); if (h < S(26)) h = S(26); h += S(16); break;
        case T_GOOD: case T_BAD: h = textH(dc, fBody, b->a, w - S(34)); if (h < S(24)) h = S(24); h += S(8); break;
        case T_BIG: y += S(8); h = S(44); break;
        case T_ANSWER: y += S(4); h = textH(dc, fSmall, b->a, w - S(200)); if (h < S(30)) h = S(30); h += S(8); break;
        case T_RAW: h = textH(dc, fMono, b->a, w); break;
        case T_TEXT: {
            if (!b->nseg) { h = S(8); break; }
            SelectObject(dc, fMono); SIZE sz; int tot = 0;
            for (int k = 0; k < b->nseg; k++) { GetTextExtentPoint32W(dc, b->seg[k].t, lstrlenW(b->seg[k].t), &sz); tot += sz.cx; }
            TEXTMETRICW tm; GetTextMetricsW(dc, &tm); h = tm.tmHeight + S(2);
            if (tot > w) { b->flag = 1; h = 0; for (int k = 0; k < b->nseg; k++) h += textH(dc, fMono, b->seg[k].t, w); } else b->flag = 0;
            break; }
        }
        b->rc.left = x; b->rc.top = y; b->rc.right = x + bw; b->rc.bottom = y + h; y += h;
    }
    if (col) y += th + gap;
    if (inG) { y += S(12); addGrp(x0, gTop, w0, y); }
    contentH = y - headH + S(24);
}

// ---------- рисование ----------
static void drawText(HDC dc, HFONT f, COLORREF c, const wchar_t *t, RECT r, UINT fl) {
    SelectObject(dc, f); SetTextColor(dc, c); SetBkMode(dc, TRANSPARENT);
    DrawTextW(dc, t, -1, &r, fl | DT_NOPREFIX);
}
static void drawBlocks(HDC dc) {
    int top = headH, bot = H - barH;
    HRGN rg = CreateRectRgn(sideW, top, W, bot); SelectClipRgn(dc, rg);
    for (int i = 0; i < ngrp; i++) {
        RECT r = grp[i]; OffsetRect(&r, 0, -scrollY); if (r.bottom < top || r.top > bot) continue;
        fillRound(dc, r, S(16), RGB(22, 25, 35)); strokeRound(dc, r, S(16), C_LINE, (float)S(1));
    }
    for (int i = 0; i < nblk; i++) {
        Block *b = &blk[i]; RECT r = b->rc; OffsetRect(&r, 0, -scrollY);
        if (r.bottom < top || r.top > bot) continue;
        switch (b->type) {
        case T_SECTION: {
            wchar_t up[256]; lstrcpynW(up, b->a, 256); CharUpperW(up);
            drawText(dc, fSect, C_ACC1 + 0, up, r, DT_SINGLELINE | DT_BOTTOM);
            SIZE sz; SelectObject(dc, fSect); GetTextExtentPoint32W(dc, up, lstrlenW(up), &sz);
            RECT ln = { r.left + sz.cx + S(12), r.bottom - S(7), r.right, r.bottom - S(6) }; HBRUSH br = CreateSolidBrush(C_LINE); FillRect(dc, &ln, br); DeleteObject(br);
            break; }
        case T_ITEM: {
            int hov = (hoverTile == i) && (mode == M_CHOOSE || mode == M_INPUT);
            if (b->flag == 1) { gradRound(dc, r, S(14), RGB(76, 45, 160), RGB(8, 98, 120)); if (hov) strokeRound(dc, r, S(14), RGB(196, 181, 253), (float)S(2)); }
            else { fillRound(dc, r, S(14), hov ? C_CARDH : C_CARD); strokeRound(dc, r, S(14), hov ? C_ACC1 : C_LINE, (float)S(1)); }
            int hero = b->flag == 1, d = hero ? S(56) : S(44);
            RECT kr = { r.left + S(16), r.top + (r.bottom - r.top - d) / 2, r.left + S(16) + d, r.top + (r.bottom - r.top - d) / 2 + d };
            if (hero) fillRound(dc, kr, S(16), RGB(255, 255, 255));
            else if (b->flag == 2) fillRound(dc, kr, S(13), C_LINE);
            else gradRound(dc, kr, S(13), C_ACC1, C_ACC2);
            if (haveIcons) drawText(dc, hero ? fIconBig : fIcon, hero ? C_ACC1 : RGB(255, 255, 255), tileIcon(b->a, b->b), kr, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            else drawText(dc, fKey, hero ? C_ACC1 : RGB(255, 255, 255), b->a, kr, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            // цифра для клавиатуры — маленькая, в углу
            int kw = S(lstrlenW(b->a) > 1 ? 30 : 22);
            RECT kp = { r.right - S(10) - kw, r.top + S(10), r.right - S(10), r.top + S(10) + S(20) };
            if (haveIcons) { fillRound(dc, kp, S(6), hero ? RGB(255, 255, 255) : C_BG); drawText(dc, fSect, hero ? C_ACC1 : C_SOFT, b->a, kp, DT_SINGLELINE | DT_CENTER | DT_VCENTER); }
            RECT tr = { kr.right + S(16), r.top + S(12), r.right - S(14) - (haveIcons ? kw : 0), r.bottom - S(10) };
            COLORREF tc = b->flag == 2 ? C_SOFT : RGB(255, 255, 255);
            HFONT tf = hero ? fHero : fBold; int lh = hero ? S(28) : S(22);
            if (b->c && *b->c) {
                int blockH = lh + S(20), ty = r.top + (r.bottom - r.top - blockH) / 2;
                RECT t1 = { tr.left, ty, tr.right, ty + lh }; drawText(dc, tf, tc, b->b, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
                RECT t2 = { tr.left, ty + lh, tr.right, ty + lh + S(20) }; drawText(dc, fSmall, hero ? RGB(221, 214, 254) : C_SOFT, b->c, t2, DT_SINGLELINE | DT_END_ELLIPSIS);
            } else drawText(dc, tf, tc, b->b, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_PROG: {
            fillRound(dc, r, S(14), C_CARD); strokeRound(dc, r, S(14), C_LINE, (float)S(1));
            wchar_t n[64]; if (b->v >= b->mx) lstrcpyW(n, L"готово"); else wsprintfW(n, L"%d из %d", b->v, b->mx);
            RECT t1 = { r.left + S(18), r.top + S(10), r.right - S(110), r.top + S(34) }; drawText(dc, fBold, RGB(255, 255, 255), b->a, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
            RECT t2 = { r.right - S(130), r.top + S(10), r.right - S(18), r.top + S(34) }; drawText(dc, fSmall, b->v >= b->mx ? C_GOOD : C_SOFT, n, t2, DT_SINGLELINE | DT_VCENTER | DT_RIGHT);
            RECT tk = { r.left + S(18), r.bottom - S(22), r.right - S(18), r.bottom - S(14) }; fillRound(dc, tk, S(4), C_BG);
            RECT fl = tk; fl.right = tk.left + (int)((long long)(tk.right - tk.left) * b->v / b->mx); if (fl.right > fl.left + S(8)) gradRound(dc, fl, S(4), C_ACC1, C_ACC2);
            break; }
        case T_SAY: {
            RECT bar = { r.left, r.top + S(2), r.left + S(4), r.bottom - S(4) }; gradRound(dc, bar, S(2), C_ACC1, C_ACC2);
            RECT tr = r; tr.left += S(16); drawText(dc, fBold, RGB(255, 255, 255), b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            break; }
        case T_RES: {
            static const wchar_t *nm[] = { L"В ПОРЯДКЕ", L"СОВЕТ", L"ВАЖНО", L"КРИТИЧНО" };
            static const COLORREF bg[] = { RGB(20, 83, 45), RGB(12, 74, 110), RGB(120, 53, 15), RGB(127, 29, 29) };
            static const COLORREF fg[] = { RGB(134, 239, 172), RGB(125, 211, 252), RGB(253, 224, 71), RGB(252, 165, 165) };
            int lv = b->v < 0 ? 0 : b->v > 3 ? 3 : b->v;
            RECT bd = { r.left, r.top + S(2), r.left + S(104), r.top + S(26) }; fillRound(dc, bd, S(12), bg[lv]);
            drawText(dc, fSect, fg[lv], nm[lv], bd, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            RECT tr = r; tr.left += S(122); tr.top += S(4); drawText(dc, fBody, RGB(229, 231, 235), b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            RECT ln = { r.left, r.bottom - 1, r.right, r.bottom }; HBRUSH lb = CreateSolidBrush(RGB(32, 36, 50)); FillRect(dc, &ln, lb); DeleteObject(lb);
            break; }
        case T_FIX: {
            int live = mode == M_CHECK && !b->mx, hv = live && hoverTile == i;
            RECT row = r; InflateRect(&row, S(8), 0); row.top += S(2); row.bottom -= S(2);
            if (hv) fillRound(dc, row, S(10), C_CARDH);
            int d = S(24); RECT cb = { r.left, r.top + S(6), r.left + d, r.top + S(6) + d };
            if (b->flag) { gradRound(dc, cb, S(7), C_ACC1, C_ACC2); drawText(dc, fBold, RGB(255, 255, 255), L"✓", cb, DT_SINGLELINE | DT_CENTER | DT_VCENTER); }
            else strokeRound(dc, cb, S(7), C_SOFT, (float)S(2));
            RECT tr = r; tr.left += S(40); tr.top += S(7);
            drawText(dc, fBold, b->flag ? RGB(255, 255, 255) : C_SOFT, b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            if (b->c && *b->c) { RECT nr = r; nr.left += S(40); nr.top = r.bottom - S(26); drawText(dc, fSmall, C_WARN, b->c, nr, DT_SINGLELINE); }
            break; }
        case T_INFO: {
            if (b->flag == 1) {
                RECT kr = r; kr.right = kr.left + S(190); kr.top += S(3); drawText(dc, fBody, C_SOFT, b->b, kr, DT_SINGLELINE | DT_END_ELLIPSIS);
                RECT vr = r; vr.left += S(210); vr.top += S(3); drawText(dc, fBold, RGB(243, 244, 246), b->c, vr, DT_WORDBREAK | DT_EDITCONTROL);
                RECT ln = { r.left, r.bottom - 1, r.right, r.bottom }; HBRUSH lb = CreateSolidBrush(RGB(32, 36, 50)); FillRect(dc, &ln, lb); DeleteObject(lb);
                break;
            }
            fillCircle(dc, r.left + S(5), r.top + S(8), S(5), C_DIM);
            RECT tr = r; tr.left += S(22); drawText(dc, fBody, RGB(209, 213, 219), b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            break; }
        case T_GOOD: case T_BAD: {
            int g = b->type == T_GOOD, d = S(22);
            fillCircle(dc, r.left, r.top + S(1), d, g ? C_GOODBG : C_WARNBG);
            RECT ic = { r.left, r.top + S(1), r.left + d, r.top + S(1) + d };
            drawText(dc, fBold, g ? C_GOOD : C_WARN, g ? L"✓" : L"!", ic, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            RECT tr = r; tr.left += S(34); tr.top += S(2);
            drawText(dc, fBody, g ? RGB(187, 247, 208) : RGB(253, 230, 138), b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            break; }
        case T_BIG: {
            SIZE sz; SelectObject(dc, fBig); GetTextExtentPoint32W(dc, b->a, lstrlenW(b->a), &sz);
            RECT pr = { r.left, r.top, r.left + sz.cx + S(40), r.bottom }; if (pr.right > r.right) pr.right = r.right;
            fillRound(dc, pr, S(22), b->col); drawText(dc, fBig, RGB(255, 255, 255), b->a, pr, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_ANSWER: {
            RECT cr = r; cr.bottom -= S(4); fillRound(dc, cr, S(10), RGB(22, 26, 37));
            RECT q = cr; q.left += S(14); q.right -= S(170); q.top += S(6);
            drawText(dc, fSmall, C_SOFT, b->a, q, DT_WORDBREAK | DT_EDITCONTROL);
            SIZE sz; SelectObject(dc, fBold); GetTextExtentPoint32W(dc, b->b, lstrlenW(b->b), &sz);
            int pw = sz.cx + S(28); if (pw > S(160)) pw = S(160);
            RECT pr = { cr.right - S(8) - pw, cr.top + (cr.bottom - cr.top - S(26)) / 2, cr.right - S(8), cr.top + (cr.bottom - cr.top - S(26)) / 2 + S(26) };
            gradRound(dc, pr, S(13), C_ACC1, C_ACC2); drawText(dc, fBold, RGB(255, 255, 255), b->b, pr, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_RAW: drawText(dc, fMono, C_SOFT, b->a, r, DT_WORDBREAK | DT_EDITCONTROL); break;
        case T_TEXT: {
            int x = r.left; SelectObject(dc, fMono);
            if (b->flag) { RECT tr = r; for (int k = 0; k < b->nseg; k++) { int hh = textH(dc, fMono, b->seg[k].t, r.right - r.left); RECT sr = tr; sr.bottom = sr.top + hh; drawText(dc, fMono, b->seg[k].fg, b->seg[k].t, sr, DT_WORDBREAK | DT_EDITCONTROL); tr.top += hh; } break; }
            for (int k = 0; k < b->nseg; k++) {
                SIZE sz; SelectObject(dc, fMono); GetTextExtentPoint32W(dc, b->seg[k].t, lstrlenW(b->seg[k].t), &sz);
                RECT sr = { x, r.top, x + sz.cx, r.bottom - S(2) };
                if (b->seg[k].hasBg) { RECT br = sr; InflateRect(&br, S(2), 0); fillRound(dc, br, S(5), b->seg[k].bg); }
                drawText(dc, fMono, b->seg[k].fg, b->seg[k].t, sr, DT_SINGLELINE | DT_VCENTER);
                x += sz.cx;
            }
            break; }
        }
    }
    SelectClipRgn(dc, NULL); DeleteObject(rg);
    // полоса прокрутки
    int view = bot - top;
    if (contentH > view) {
        int th = view * view / contentH; if (th < S(30)) th = S(30);
        int ty = top + (view - th) * scrollY / (contentH - view);
        RECT sb = { W - S(8), ty + S(4), W - S(4), ty + th - S(4) }; fillRound(dc, sb, S(2), C_LINE);
    }
}
static void drawHeader(HDC dc) {
    RECT h = { 0, 0, W, headH }; HBRUSH br = CreateSolidBrush(C_HEAD); FillRect(dc, &h, br); DeleteObject(br);
    RECT ln = { 0, headH - S(3), W, headH }; gradRound(dc, ln, 0, C_ACC1, C_ACC2);
    int pad = S(28), d = S(48);
    RECT lg = { pad, (headH - d) / 2, pad + d, (headH - d) / 2 + d }; gradRound(dc, lg, S(14), C_ACC1, C_ACC2);
    // значок флешки
    RECT body = { lg.left + S(16), lg.top + S(16), lg.right - S(16), lg.bottom - S(9) }; fillRound(dc, body, S(4), RGB(255, 255, 255));
    RECT cap = { lg.left + S(19), lg.top + S(9), lg.right - S(19), lg.top + S(17) }; fillRound(dc, cap, S(2), RGB(237, 233, 254));
    int tx = lg.right + S(16);
    RECT t1 = { tx, S(12), W - S(300), S(12) + S(32) }; drawText(dc, fTitle, RGB(255, 255, 255), L"Флешка мастера", t1, DT_SINGLELINE | DT_VCENTER);
    wchar_t sub[1100]; sub[0] = 0;
    if (*subTitle) { lstrcpynW(sub, subTitle, 512); }
    if (*pcLine) { if (*sub) lstrcatW(sub, L"   ·   "); wcsncat(sub, pcLine, 560); }
    RECT t2 = { tx, S(46), W - S(260), S(46) + S(22) }; drawText(dc, fSub, C_SOFT, sub, t2, DT_SINGLELINE | DT_END_ELLIPSIS);
    if (*updNote) {
        RECT ur = { tx, S(70), W - S(260), S(70) + S(16) }; drawText(dc, fSmall, C_ACC2, updNote, ur, DT_SINGLELINE | DT_END_ELLIPSIS);
    }
    if (stickState) {
        SIZE sz; SelectObject(dc, fSmall); GetTextExtentPoint32W(dc, stickText, lstrlenW(stickText), &sz);
        RECT pr = { W - pad - sz.cx - S(44), (headH - S(32)) / 2, W - pad, (headH - S(32)) / 2 + S(32) };
        fillRound(dc, pr, S(16), stickState == 1 ? RGB(20, 54, 38) : RGB(66, 40, 12));
        fillCircle(dc, pr.left + S(14), pr.top + S(11), S(10), stickState == 1 ? C_GOOD : C_WARN);
        RECT tr = pr; tr.left += S(32); drawText(dc, fSmall, stickState == 1 ? RGB(187, 247, 208) : RGB(253, 230, 138), stickText, tr, DT_SINGLELINE | DT_VCENTER);
    }
}
static void drawBar(HDC dc) {
    if (screen == 0 || barH <= 0) return;
    int top = H - barH, pad = S(28), L0 = sideW + pad;
    RECT b = { sideW, top, W, H }; HBRUSH br = CreateSolidBrush(C_HEAD); FillRect(dc, &b, br); DeleteObject(br);
    RECT ln = { sideW, top, W, top + 1 }; br = CreateSolidBrush(C_LINE); FillRect(dc, &ln, br); DeleteObject(br);
    pad = L0;
    if (mode == M_BUSY && progM > 0) {
        wchar_t s[320]; wsprintfW(s, L"%s  ·  %d из %d", progLabel, progV, progM);
        int mid = (sideW + W) / 2;
        RECT tr = { pad, top, mid - S(70), H - S(6) }; drawText(dc, fBold, RGB(255, 255, 255), s, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        RECT tk = { mid - S(60), top + barH / 2 - S(4), W - S(28), top + barH / 2 + S(4) }; fillRound(dc, tk, S(4), C_CARD);
        RECT fl = tk; fl.right = tk.left + (int)((long long)(tk.right - tk.left) * progV / progM); if (fl.right > fl.left + S(8)) gradRound(dc, fl, S(4), C_ACC1, C_ACC2);
        return;
    }
    if (mode == M_BUSY) {
        int mid = (sideW + W) / 2;
        RECT tr = { pad, top, mid, H - S(6) }; drawText(dc, fBold, RGB(255, 255, 255), engineAlive ? L"Работаю…" : L"Открываю…", tr, DT_SINGLELINE | DT_VCENTER);
        RECT tk = { mid - S(60), top + barH / 2 - S(3), W - S(28), top + barH / 2 + S(3) }; fillRound(dc, tk, S(3), C_CARD);
        int tw = tk.right - tk.left, sw = tw / 4, pos = (anim * S(6)) % (tw + sw) - sw;
        RECT seg = { tk.left + pos, tk.top, tk.left + pos + sw, tk.bottom }; if (seg.left < tk.left) seg.left = tk.left; if (seg.right > tk.right) seg.right = tk.right;
        if (seg.right > seg.left + S(6)) gradRound(dc, seg, S(3), C_ACC1, C_ACC2);
        return;
    }
    int textR = nbtn ? btn[0].r.left - S(16) : W - S(28);
    if (mode == M_INPUT) {
        textR = pad + (W - sideW - 2 * S(28)) / 2 - S(10);
        RECT er; GetWindowRect(hEdit, &er); MapWindowPoints(NULL, hwnd, (POINT *)&er, 2); InflateRect(&er, S(12), S(9));
        fillRound(dc, er, S(10), C_CARD); strokeRound(dc, er, S(10), C_ACC1, (float)S(1));
    }
    RECT tr = { pad, top + S(18), textR, H - S(14) };
    if (mode == M_ASKT) {
        tr.bottom -= S(22);
        long long left = (long long)(asktEnd - GetTickCount64()); if (left < 0) left = 0;
        wchar_t s[128]; wsprintfW(s, L"Осталось %d сек. Не ответишь — верну как было.", (int)((left + 999) / 1000));
        RECT sr = { pad, H - S(36), textR, H - S(12) }; drawText(dc, fSmall, C_WARN, s, sr, DT_SINGLELINE);
    }
    int th = textH(dc, fBold, prompt, tr.right - tr.left);
    if (th < tr.bottom - tr.top) { int off = (tr.bottom - tr.top - th) / 2; tr.top += off; }
    drawText(dc, fBold, RGB(255, 255, 255), prompt, tr, DT_WORDBREAK | DT_EDITCONTROL | DT_END_ELLIPSIS);
    for (int i = 0; i < nbtn; i++) {
        RECT r = btn[i].r; int hov = hover == i;
        if (btn[i].style == 1) { gradRound(dc, r, S(12), hov ? RGB(160, 120, 255) : C_ACC1, hov ? RGB(40, 200, 230) : C_ACC2); }
        else { fillRound(dc, r, S(12), hov ? C_CARDH : C_CARD); strokeRound(dc, r, S(12), C_LINE, (float)S(1)); }
        drawText(dc, fBtn, RGB(255, 255, 255), btn[i].label, r, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    }
}
static void gatherPc(void) {
    wchar_t v[256]; DWORD sz; const wchar_t *k = L"SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion";
    wchar_t prod[128] = L"Windows", disp[32] = L"", build[32] = L"";
    sz = sizeof prod; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"ProductName", RRF_RT_REG_SZ, NULL, prod, &sz);
    sz = sizeof disp; if (RegGetValueW(HKEY_LOCAL_MACHINE, k, L"DisplayVersion", RRF_RT_REG_SZ, NULL, disp, &sz) != ERROR_SUCCESS) { sz = sizeof disp; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"ReleaseId", RRF_RT_REG_SZ, NULL, disp, &sz); }
    sz = sizeof build; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"CurrentBuild", RRF_RT_REG_SZ, NULL, build, &sz);
    if (_wtoi(build) >= 22000) { wchar_t *p = wcsstr(prod, L"Windows 10"); if (p) p[9] = L'1'; }
    wsprintfW(pcWin, L"%s%s%s", prod, *disp ? L" " : L"", disp);
    v[0] = 0; sz = sizeof v; RegGetValueW(HKEY_LOCAL_MACHINE, L"HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", L"ProcessorNameString", RRF_RT_REG_SZ, NULL, v, &sz);
    { wchar_t *o = pcCpu; int sp = 1; for (wchar_t *q = v; *q && o < pcCpu + 150; q++) { if (*q == L' ') { if (!sp) *o++ = L' '; sp = 1; } else { *o++ = *q; sp = 0; } } if (o > pcCpu && o[-1] == L' ') o--; *o = 0; }
    if (!*pcCpu) lstrcpyW(pcCpu, L"не узнал");
    MEMORYSTATUSEX ms; ms.dwLength = sizeof ms;
    if (GlobalMemoryStatusEx(&ms)) { wsprintfW(pcRam, L"%d ГБ, занято %d%%", (int)((ms.ullTotalPhys + (512ull << 20)) >> 30), (int)ms.dwMemoryLoad); pcRamPct = (int)ms.dwMemoryLoad; }
    wchar_t win[MAX_PATH], root[4]; GetWindowsDirectoryW(win, MAX_PATH); root[0] = win[0]; root[1] = L':'; root[2] = L'\\'; root[3] = 0;
    ULARGE_INTEGER fr, tot, tf;
    if (GetDiskFreeSpaceExW(root, &fr, &tot, &tf) && tot.QuadPart) {
        wsprintfW(pcDisk, L"свободно %d из %d ГБ", (int)(fr.QuadPart >> 30), (int)(tot.QuadPart >> 30));
        pcDiskPct = (int)(100 - fr.QuadPart * 100 / tot.QuadPart);
    }
}
static int engineBusy(void) { return engineAlive && !initRunning; }
static void drawSidebar(HDC dc) {
    RECT sb = { 0, headH, sideW, H }; HBRUSH br = CreateSolidBrush(RGB(18, 20, 29)); FillRect(dc, &sb, br); DeleteObject(br);
    RECT ln = { sideW - 1, headH, sideW, H }; br = CreateSolidBrush(C_LINE); FillRect(dc, &ln, br); DeleteObject(br);
    int y = headH + S(14), ih = S(42);
    for (int i = 0; i < NNAV; i++) {
        if (i == 1 || i == 6) y += S(10);
        RECT r = { S(10), y, sideW - S(10), y + ih }; navR[i] = r; y += ih + S(2);
        int act = (i == 0 && screen == 0) || (i > 0 && i == activeNav && screen == 1);
        int dis = engineBusy() && !act;
        if (act) { gradRound(dc, r, S(11), RGB(66, 44, 140), RGB(10, 76, 96)); RECT ab = { r.left, r.top + S(10), r.left + S(4), r.bottom - S(10) }; fillRound(dc, ab, S(2), RGB(255, 255, 255)); }
        else if (hoverNav == i && !dis) fillRound(dc, r, S(11), C_CARD);
        COLORREF tc = act ? RGB(255, 255, 255) : dis ? C_DIM : RGB(209, 213, 219);
        RECT ir = { r.left + S(12), r.top, r.left + S(40), r.bottom };
        if (haveIcons) drawText(dc, fIcon, act ? RGB(255, 255, 255) : dis ? C_DIM : C_ACC2, nav[i].icon, ir, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
        else fillCircle(dc, ir.left + S(9), r.top + (ih - S(10)) / 2, S(10), act ? RGB(255, 255, 255) : C_ACC1);
        RECT tr = { r.left + S(48), r.top, r.right - S(6), r.bottom }; drawText(dc, act ? fBold : fBody, tc, nav[i].label, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    }
    RECT vr = { S(20), H - S(52), sideW - S(10), H - S(32) }; drawText(dc, fSmall, C_DIM, L"Перед изменениями — точка", vr, DT_SINGLELINE | DT_END_ELLIPSIS);
    RECT vr2 = { S(20), H - S(32), sideW - S(10), H - S(12) }; drawText(dc, fSmall, C_DIM, L"восстановления. Версия 18", vr2, DT_SINGLELINE | DT_END_ELLIPSIS);
}
static void addHot(RECT r, int n) { if (nhot < 16) { hot[nhot].r = r; hot[nhot].nav = n; nhot++; } }
static void statCard(HDC dc, RECT r, const wchar_t *icon, const wchar_t *cap, const wchar_t *val, int pct) {
    fillRound(dc, r, S(16), C_CARD); strokeRound(dc, r, S(16), C_LINE, (float)S(1));
    RECT ic = { r.left + S(16), r.top + S(14), r.left + S(48), r.top + S(46) }; fillRound(dc, ic, S(10), RGB(30, 41, 59));
    if (haveIcons) drawText(dc, fIcon, C_ACC2, icon, ic, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    RECT cr = { ic.right + S(12), r.top + S(14), r.right - S(12), r.top + S(46) }; drawText(dc, fSect, C_SOFT, cap, cr, DT_SINGLELINE | DT_VCENTER);
    RECT vr = { r.left + S(16), r.top + S(54), r.right - S(14), r.bottom - S(22) }; drawText(dc, fBold, RGB(255, 255, 255), val, vr, DT_WORDBREAK | DT_END_ELLIPSIS | DT_EDITCONTROL);
    if (pct >= 0) {
        RECT tk = { r.left + S(16), r.bottom - S(18), r.right - S(16), r.bottom - S(12) }; fillRound(dc, tk, S(3), C_BG);
        RECT fl = tk; fl.right = tk.left + (tk.right - tk.left) * pct / 100; COLORREF a = pct >= 90 ? RGB(239, 68, 68) : pct >= 75 ? C_WARN : C_ACC1, b2 = pct >= 90 ? RGB(248, 113, 113) : pct >= 75 ? RGB(253, 224, 71) : C_ACC2;
        if (fl.right > fl.left + S(6)) gradRound(dc, fl, S(3), a, b2);
    }
}
static void drawHome(HDC dc) {
    nhot = 0;
    int pad = S(28), x0 = sideW + pad, w = W - sideW - 2 * pad, y0 = headH + S(22) - scrollY, y = y0;
    HRGN rg = CreateRectRgn(sideW, headH, W, H); SelectClipRgn(dc, rg);
    // главная карточка
    RECT hero = { x0, y, x0 + w, y + S(150) }; int hov = hoverHot == 0;
    gradRound(dc, hero, S(20), hov ? RGB(92, 58, 190) : RGB(76, 45, 160), hov ? RGB(10, 118, 142) : RGB(8, 98, 120));
    int d = S(72); RECT ic = { hero.left + S(28), hero.top + (S(150) - d) / 2, hero.left + S(28) + d, hero.top + (S(150) - d) / 2 + d };
    fillRound(dc, ic, S(20), RGB(255, 255, 255));
    drawText(dc, haveIcons ? fIconBig : fHero, C_ACC1, haveIcons ? L"\xE945" : L"✓", ic, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    int bw = S(210); RECT bt = { hero.right - S(28) - bw, hero.top + (S(150) - S(50)) / 2, hero.right - S(28), hero.top + (S(150) - S(50)) / 2 + S(50) };
    int narrow = w < S(640); if (narrow) { bt.top = hero.bottom - S(62); bt.bottom = hero.bottom - S(16); }
    RECT t1 = { ic.right + S(24), hero.top + S(36), (narrow ? hero.right : bt.left) - S(16), hero.top + S(70) }; drawText(dc, fTitle, RGB(255, 255, 255), L"Проверить и ускорить ПК", t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    RECT t2 = { ic.right + S(24), hero.top + S(72), (narrow ? hero.right : bt.left) - S(16), hero.top + S(118) };
    drawText(dc, fSub, RGB(221, 214, 254), L"Сам найдёт, что тормозит, и спросит, что исправить. Ничего не меняет без твоего «да».", t2, DT_WORDBREAK | DT_END_ELLIPSIS);
    if (!narrow) { fillRound(dc, bt, S(25), RGB(255, 255, 255)); drawText(dc, fBtn, C_ACC1, L"Начать проверку", bt, DT_SINGLELINE | DT_CENTER | DT_VCENTER); }
    addHot(hero, 1);
    y = hero.bottom + S(18);
    // карточки ПК
    int cols = w > S(860) ? 4 : 2, gap = S(14), cw = (w - gap * (cols - 1)) / cols, chh = S(118);
    struct { const wchar_t *ic, *cap, *val; int pct; } c[4] = {
        { L"\xE770", L"WINDOWS", pcWin, -1 }, { L"\xE950", L"ПРОЦЕССОР", pcCpu, -1 },
        { L"\xE964", L"ПАМЯТЬ", pcRam, pcRamPct }, { L"\xEDA2", L"СИСТЕМНЫЙ ДИСК", pcDisk, pcDiskPct } };
    for (int i = 0; i < 4; i++) {
        int cx = x0 + (i % cols) * (cw + gap), cy = y + (i / cols) * (chh + gap);
        RECT r = { cx, cy, cx + cw, cy + chh }; statCard(dc, r, c[i].ic, c[i].cap, c[i].val, c[i].pct);
    }
    y += ((4 + cols - 1) / cols) * (chh + gap) + S(12);
    // остальные инструменты — плитками
    RECT st = { x0, y, x0 + w, y + S(24) }; drawText(dc, fSect, C_ACC1, L"ИНСТРУМЕНТЫ", st, DT_SINGLELINE | DT_BOTTOM);
    y += S(36);
    int tc = w > S(860) ? 3 : 2, tw = (w - gap * (tc - 1)) / tc, th = S(76), k = 0;
    for (int i = 2; i < NNAV; i++, k++) {
        int tx = x0 + (k % tc) * (tw + gap), ty = y + (k / tc) * (th + gap);
        RECT r = { tx, ty, tx + tw, ty + th }; int hv = hoverHot == nhot;
        fillRound(dc, r, S(14), hv ? C_CARDH : C_CARD); strokeRound(dc, r, S(14), hv ? C_ACC1 : C_LINE, (float)S(1));
        RECT kr = { r.left + S(16), r.top + (th - S(44)) / 2, r.left + S(60), r.top + (th - S(44)) / 2 + S(44) }; gradRound(dc, kr, S(13), C_ACC1, C_ACC2);
        if (haveIcons) drawText(dc, fIcon, RGB(255, 255, 255), nav[i].icon, kr, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
        RECT a = { kr.right + S(14), r.top + S(16), r.right - S(12), r.top + S(40) }; drawText(dc, fBold, RGB(255, 255, 255), nav[i].label, a, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        RECT b = { kr.right + S(14), r.top + S(40), r.right - S(12), r.top + S(60) }; drawText(dc, fSmall, C_SOFT, nav[i].hint, b, DT_SINGLELINE | DT_END_ELLIPSIS);
        addHot(r, i);
    }
    y += ((NNAV - 2 + tc - 1) / tc) * (th + gap);
    contentH = y + scrollY - headH + S(12);
    SelectClipRgn(dc, NULL); DeleteObject(rg);
}
static int navAt(int x, int y) { POINT p = { x, y }; if (x >= sideW) return -1; for (int i = 0; i < NNAV; i++) if (PtInRect(&navR[i], p)) return i; return -1; }
static int hotAt(int x, int y) { POINT p = { x, y }; if (screen != 0 || y < headH) return -1; for (int i = 0; i < nhot; i++) if (PtInRect(&hot[i].r, p)) return i; return -1; }
static void relayout(int stick);
static void startAction(int i) {
    wchar_t a[64]; wsprintfW(a, L"-Action %s", nav[i].action);
    clearAll(); screen = 1; activeNav = i; progM = 0; scrollY = 0; lstrcpynW(subTitle, nav[i].label, 512);
    if (!startEngine(L"Uskorit-Perenesti.ps1", a)) {
        handleProto(L"BAD\tНе нашёл файлы программы на флешке. Открой программу с интернетом — она докачает.");
        mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Не запустилось.", 2048); addBtn(L"На главную", "", 1); layoutBar(); relayout(1); return;
    }
    setBusy(); relayout(1);
}
static void goNav(int i) {
    if (i < 0 || i >= NNAV) return;
    if (engineBusy()) { MessageBeep(MB_ICONINFORMATION); return; }   // идёт работа — сначала её закончить
    if (i == 0) { screen = 0; activeNav = -1; clearAll(); scrollY = 0; lstrcpyW(subTitle, L"главная"); layoutBar(); InvalidateRect(hwnd, NULL, FALSE); return; }
    if (initRunning) { pendingNav = i; clearAll(); screen = 1; activeNav = i; lstrcpynW(subTitle, nav[i].label, 512); setBusy(); relayout(1); return; }
    startAction(i);
}
static void clampScroll(void) { int view = H - barH - headH, mx = contentH - view; if (mx < 0) mx = 0; if (scrollY > mx) scrollY = mx; if (scrollY < 0) scrollY = 0; }
static void paint(HDC wdc) {
    HDC dc = CreateCompatibleDC(wdc); HBITMAP bm = CreateCompatibleBitmap(wdc, W, H); HGDIOBJ old = SelectObject(dc, bm);
    RECT all = { 0, 0, W, H }; HBRUSH br = CreateSolidBrush(C_BG); FillRect(dc, &all, br); DeleteObject(br);
    if (screen == 0) drawHome(dc); else drawBlocks(dc);
    drawSidebar(dc); drawHeader(dc); drawBar(dc);
    BitBlt(wdc, 0, 0, W, H, dc, 0, 0, SRCCOPY);
    SelectObject(dc, old); DeleteObject(bm); DeleteDC(dc);
}
static void relayout(int stick) {
    if (screen == 0) { clampScroll(); InvalidateRect(hwnd, NULL, FALSE); return; }
    HDC dc = GetDC(hwnd); int view = H - barH - headH, wasBottom = scrollY >= contentH - view - S(4);
    layout(dc); ReleaseDC(hwnd, dc);
    if (stick || wasBottom) scrollY = contentH;
    clampScroll(); InvalidateRect(hwnd, NULL, FALSE);
}

// ---------- окно ----------
static LRESULT CALLBACK EditProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    if (m == WM_KEYDOWN && w == VK_RETURN) { answer(0); return 0; }
    if (m == WM_CHAR && (w == '\r' || w == '\n')) return 0;
    return CallWindowProcW(editOld, h, m, w, l);
}
static int tileAt(int x, int y) {
    if (y < headH || y > H - barH) return -1;
    for (int i = 0; i < nblk; i++) if (blk[i].type == T_ITEM || (blk[i].type == T_FIX && mode == M_CHECK && !blk[i].mx)) { RECT r = blk[i].rc; OffsetRect(&r, 0, -scrollY); POINT p = { x, y }; if (PtInRect(&r, p)) return i; }
    return -1;
}
static int btnAt(int x, int y) { POINT p = { x, y }; for (int i = 0; i < nbtn; i++) if (PtInRect(&btn[i].r, p)) return i; return -1; }

static LRESULT CALLBACK WndProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_CREATE: {
        hwnd = h; HDC dc = GetDC(h); dpi = GetDeviceCaps(dc, LOGPIXELSY); ReleaseDC(h, dc);
        hEdit = CreateWindowExW(0, L"EDIT", L"", WS_CHILD | ES_AUTOHSCROLL, 0, 0, 10, 10, h, (HMENU)100, NULL, NULL);
        editOld = (WNDPROC)SetWindowLongPtrW(hEdit, GWLP_WNDPROC, (LONG_PTR)EditProc);
        makeFonts(); brEdit = CreateSolidBrush(C_CARD); headH = S(88); barH = S(58); sideW = S(240); gatherPc();
        SetTimer(h, 1, 30, NULL);
        return 0; }
    case WM_CTLCOLOREDIT: SetTextColor((HDC)w, RGB(255, 255, 255)); SetBkColor((HDC)w, C_CARD); return (LRESULT)brEdit;
    case WM_SIZE: W = LOWORD(l); H = HIWORD(l); sideW = W < S(980) ? S(206) : S(240); layoutBar(); relayout(0); return 0;
    case WM_GETMINMAXINFO: { MINMAXINFO *mm = (MINMAXINFO *)l; mm->ptMinTrackSize.x = S(820); mm->ptMinTrackSize.y = S(560); return 0; }
    case WM_ERASEBKGND: return 1;
    case WM_PAINT: { PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps); paint(dc); EndPaint(h, &ps); return 0; }
    case WM_TIMER:
        if (w == 2) { KillTimer(h, 2); if (relayPending) { relayPending = 0; relayout(0); } return 0; }
        if (mode == M_BUSY) { anim++; RECT r = { 0, H - barH, W, H }; InvalidateRect(h, &r, FALSE); }
        else if (mode == M_ASKT) {
            if (GetTickCount64() >= asktEnd) { addAnswer(prompt, L"Нет ответа — вернул как было"); sendReply("н"); setBusy(); relayout(1); }
            else { RECT r = { 0, H - barH, W, H }; InvalidateRect(h, &r, FALSE); }
        } else KillTimer(h, 1);
        return 0;
    case WM_MOUSEWHEEL: scrollY -= GET_WHEEL_DELTA_WPARAM(w) * S(60) / WHEEL_DELTA; clampScroll(); InvalidateRect(h, NULL, FALSE); return 0;
    case WM_MOUSEMOVE: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l), b = screen ? btnAt(x, y) : -1, t = screen ? tileAt(x, y) : -1, nv = navAt(x, y), ht = hotAt(x, y);
        if (b != hover || t != hoverTile || nv != hoverNav || ht != hoverHot) { hover = b; hoverTile = t; hoverNav = nv; hoverHot = ht; InvalidateRect(h, NULL, FALSE); }
        TRACKMOUSEEVENT te = { sizeof te, TME_LEAVE, h, 0 }; TrackMouseEvent(&te);
        return 0; }
    case WM_MOUSELEAVE: hover = hoverTile = hoverNav = hoverHot = -1; InvalidateRect(h, NULL, FALSE); return 0;
    case WM_SETCURSOR:
        if (LOWORD(l) == HTCLIENT) {
            POINT p; GetCursorPos(&p); ScreenToClient(h, &p);
            int t = screen ? tileAt(p.x, p.y) : -1, nv = navAt(p.x, p.y);
            if ((screen && btnAt(p.x, p.y) >= 0) || hotAt(p.x, p.y) >= 0 || (nv >= 0 && !engineBusy()) || (t >= 0 && (mode == M_CHOOSE || mode == M_INPUT || mode == M_CHECK))) { SetCursor(LoadCursor(NULL, IDC_HAND)); return TRUE; }
        }
        break;
    case WM_LBUTTONUP: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l), b = screen ? btnAt(x, y) : -1, t = screen ? tileAt(x, y) : -1, nv = navAt(x, y), ht = hotAt(x, y);
        if (nv >= 0) goNav(nv);
        else if (ht >= 0) goNav(hot[ht].nav);
        else if (b >= 0) { answer(b); relayout(1); }
        else if (t >= 0 && blk[t].type == T_FIX && mode == M_CHECK) { blk[t].flag ^= 1; InvalidateRect(h, NULL, FALSE); }
        else if (t >= 0 && blk[t].type == T_ITEM && (mode == M_CHOOSE || mode == M_INPUT)) { answerKey(blk[t].a); relayout(0); }
        return 0; }
    case WM_KEYDOWN:
        if (w == VK_NEXT || w == VK_PRIOR) { scrollY += (w == VK_NEXT ? 1 : -1) * (H - barH - headH) * 9 / 10; clampScroll(); InvalidateRect(h, NULL, FALSE); }
        else if (w == VK_HOME) { scrollY = 0; InvalidateRect(h, NULL, FALSE); }
        else if (w == VK_END) { scrollY = contentH; clampScroll(); InvalidateRect(h, NULL, FALSE); }
        else if (w == VK_RETURN && (mode == M_PAUSE || mode == M_DONE)) { answer(0); relayout(1); }
        return 0;
    case WM_CHAR:
        if (w >= '0' && w <= '9') {
            wchar_t k[2] = { (wchar_t)w, 0 };
            if (mode == M_CHOOSE) { for (int i = 0; i < nblk; i++) if (blk[i].type == T_ITEM && !wcscmp(blk[i].a, k)) { answerKey(k); relayout(0); break; } }
            else if (mode == M_ASK3 && w >= '1' && w <= '3') { answer((int)(w - '1')); relayout(1); }
        }
        return 0;
    case WM_APP_LINE: {
        char *s = (char *)l;
        if (initRunning) {   // подготовка флешки в фоне: на экран — только состояние флешки
            if (!w && !strncmp(s, "@@STICK", 7)) {
                int n = MultiByteToWideChar(CP_UTF8, 0, s + 2, -1, NULL, 0); wchar_t *ws = malloc((n + 1) * sizeof(wchar_t));
                MultiByteToWideChar(CP_UTF8, 0, s + 2, -1, ws, n); ws[n] = 0; handleProto(ws); free(ws); InvalidateRect(h, NULL, FALSE);
            }
            free(s); return 0;
        }
        if (!w && s[0] == '@' && s[1] == '@') {
            int n = MultiByteToWideChar(CP_UTF8, 0, s + 2, -1, NULL, 0); wchar_t *ws = malloc((n + 1) * sizeof(wchar_t));
            MultiByteToWideChar(CP_UTF8, 0, s + 2, -1, ws, n); ws[n] = 0;
            handleProto(ws); free(ws);
        } else handleRaw(s, (int)w);
        free(s);
        if (!IsWindow(h)) return 0;
        if (mode != M_BUSY) { relayPending = 0; KillTimer(h, 2); relayout(1); }   // вопрос — показать сразу
        else if (!relayPending) { relayPending = 1; SetTimer(h, 2, 60, NULL); }   // поток строк — раскладка раз в 60 мс, окно не тормозит
        return 0; }
    case WM_APP_EXIT:
        engineAlive = 0;
        if (initRunning) { initRunning = 0; if (pendingNav > 0) { int p = pendingNav; pendingNav = -1; startAction(p); } else InvalidateRect(h, NULL, FALSE); return 0; }
        if ((lastPauseClose && startMode) || closeAsked) { DestroyWindow(h); return 0; }
        mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Готово.", 2048);
        if (startMode) addBtn(L"Закрыть окно", "x", 1); else addBtn(L"На главную", "", 1);
        ShowWindow(hEdit, SW_HIDE); layoutBar(); relayout(1);
        return 0;
    case WM_APP_UPD:
        if ((int)w == 1) lstrcpynW(updNote, L"Скачал свежую версию — она откроется при следующем запуске", 160);
        InvalidateRect(h, NULL, FALSE); return 0;
    case WM_APP_READY: {
        updating = 0;
        if ((int)w >= 11) {
            activeNav = (int)w == 13 ? 2 : 4;
            int ok2 = (int)w == 11 ? startEngine(L"Ekran-Migaet.ps1", L"-After") : (int)w == 12 ? startEngine(L"Ekran-Migaet.ps1", L"") : startEngine(L"Uskorit-Perenesti.ps1", L"-Zamer");
            if (!ok2) {
                handleProto(L"BAD\tНе нашёл файлы программы на флешке. Открой Fleshka-Mastera.exe с интернетом — она докачает.");
                mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Программа не запустилась.", 2048); addBtn(L"Закрыть окно", "x", 1);
                ShowWindow(hEdit, SW_HIDE); layoutBar(); relayout(1);
            }
            return 0;
        }
        if ((int)w < 0) {
            handleProto(L"BAD\tНет интернета, а программы на флешке ещё нет. Подключи интернет и открой снова.");
            mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Не получилось скачать программу.", 2048); addBtn(L"Закрыть окно", "x", 1);
            ShowWindow(hEdit, SW_HIDE); layoutBar(); relayout(1); return 0;
        }
        screen = 0; activeNav = -1; clearAll(); lstrcpyW(subTitle, L"главная"); initRunning = 1;
        if (startEngine(L"Uskorit-Perenesti.ps1", L"-Action init")) { layoutBar(); InvalidateRect(h, NULL, FALSE); return 0; }
        initRunning = 0; screen = 1;
        {
            handleProto(L"BAD\tНе нашёл части программы. Подключи интернет и открой снова — скачаю.");
            mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Программа не запустилась.", 2048); addBtn(L"Закрыть окно", "x", 1);
            ShowWindow(hEdit, SW_HIDE); layoutBar(); relayout(1);
        }
        return 0; }
    case WM_CLOSE:
        if (!engineAlive || initRunning) { DestroyWindow(h); return 0; }
        if (mode == M_BUSY) {
            MessageBoxW(h, L"Сейчас программа работает. Закрыть окно можно, когда она спросит что-то или закончит — так ничего не сломается.", L"Флешка мастера", MB_ICONINFORMATION);
            return 0;
        }
        if (mode == M_ASKT) { closeAsked = 1; addAnswer(prompt, L"Окно закрывают — вернул как было"); sendReply("н"); setBusy(); relayout(1); return 0; }
        CloseHandle(hInW); hInW = NULL; DestroyWindow(h); return 0;
    case WM_DESTROY:
        if (tempHome && home[0]) {   // запуск без флешки: временную папку убираем за собой
            wchar_t c[1024]; STARTUPINFOW si; PROCESS_INFORMATION pi; memset(&si, 0, sizeof si); si.cb = sizeof si;
            wsprintfW(c, L"cmd.exe /c ping -n 4 127.0.0.1 >nul & rd /s /q \"%s\"", home);
            if (CreateProcessW(NULL, c, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) { CloseHandle(pi.hProcess); CloseHandle(pi.hThread); }
        }
        PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(h, m, w, l);
}

// ---------- чтение вывода движка ----------
static HANDLE hOutR;
static void post(char *buf, int len, int part) {
    char *s = malloc(len + 1); memcpy(s, buf, len); s[len] = 0;
    PostMessageW(hwnd, WM_APP_LINE, (WPARAM)part, (LPARAM)s);
}
static DWORD WINAPI Reader(LPVOID p) {
    (void)p; static char in[8192]; int cap = 65536, len = 0, cr = 0; char *line = malloc(cap); DWORD n;
    while (ReadFile(hOutR, in, sizeof in, &n, NULL) && n > 0) {
        for (DWORD i = 0; i < n; i++) {
            char c = in[i];
            if (cr) { cr = 0; if (c == '\n') { post(line, len, 0); len = 0; continue; } post(line, len, 1); len = 0; }
            if (c == '\r') { cr = 1; continue; }
            if (c == '\n') { post(line, len, 0); len = 0; continue; }
            if (len < cap - 1) line[len++] = c; else { post(line, len, 0); len = 0; line[len++] = c; }
        }
    }
    if (len) post(line, len, 0);
    free(line);
    return 0;
}
static HANDLE hReader;
static DWORD WINAPI Watcher(LPVOID p) {
    (void)p;
    WaitForSingleObject(hProc, INFINITE);
    // если какой-то запущенный процесс держит вывод открытым — не ждём его вечно
    if (WaitForSingleObject(hReader, 3000) == WAIT_TIMEOUT) { CancelSynchronousIo(hReader); WaitForSingleObject(hReader, 2000); }
    PostMessageW(hwnd, WM_APP_EXIT, 0, 0);
    return 0;
}
static int startEngine(const wchar_t *script, const wchar_t *args) {
    wchar_t dir[MAX_PATH], path[MAX_PATH], ps[MAX_PATH], cmd[2048];
    wsprintfW(dir, L"%s\\MASTER", home);
    wsprintfW(path, L"%s\\%s", dir, script);
    if (GetFileAttributesW(path) == INVALID_FILE_ATTRIBUTES) return 0;
    GetSystemDirectoryW(ps, MAX_PATH); lstrcatW(ps, L"\\WindowsPowerShell\\v1.0\\powershell.exe");
    wsprintfW(cmd, L"\"%s\" -NoProfile -ExecutionPolicy Bypass -File \"%s\" %s", ps, path, args);
    SECURITY_ATTRIBUTES sa = { sizeof sa, NULL, TRUE };
    HANDLE oR, oW, iR, iW;
    if (!CreatePipe(&oR, &oW, &sa, 0) || !CreatePipe(&iR, &iW, &sa, 0)) return 0;
    SetHandleInformation(oR, HANDLE_FLAG_INHERIT, 0); SetHandleInformation(iW, HANDLE_FLAG_INHERIT, 0);
    STARTUPINFOW si; memset(&si, 0, sizeof si); si.cb = sizeof si;
    si.dwFlags = STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW; si.wShowWindow = SW_HIDE;
    si.hStdInput = iR; si.hStdOutput = oW; si.hStdError = oW;
    SetEnvironmentVariableW(L"MK_GUI", L"1");
    PROCESS_INFORMATION pi;
    if (!CreateProcessW(NULL, cmd, NULL, NULL, TRUE, CREATE_NO_WINDOW, NULL, dir, &si, &pi)) { CloseHandle(oR); CloseHandle(oW); CloseHandle(iR); CloseHandle(iW); return 0; }
    CloseHandle(oW); CloseHandle(iR); CloseHandle(pi.hThread);
    hOutR = oR; hInW = iW; hProc = pi.hProcess; engineAlive = 1;
    hReader = CreateThread(NULL, 0, Reader, NULL, 0, NULL);
    CreateThread(NULL, 0, Watcher, NULL, 0, NULL);
    return 1;
}


// ---------- одна программа: найти флешку, взять свежую версию с GitHub ----------
static DWORD runHidden(wchar_t *cmd) {
    STARTUPINFOW si; PROCESS_INFORMATION pi; DWORD code = 9999; memset(&si, 0, sizeof si); si.cb = sizeof si;
    if (!CreateProcessW(NULL, cmd, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) return 9999;
    WaitForSingleObject(pi.hProcess, INFINITE); GetExitCodeProcess(pi.hProcess, &code);
    CloseHandle(pi.hProcess); CloseHandle(pi.hThread); return code;
}
static LONGLONG fsz(const wchar_t *p) {
    WIN32_FILE_ATTRIBUTE_DATA a; if (!GetFileAttributesExW(p, GetFileExInfoStandard, &a)) return -1;
    return ((LONGLONG)a.nFileSizeHigh << 32) | a.nFileSizeLow;
}
static int hasKit(const wchar_t *root) { wchar_t p[MAX_PATH]; wsprintfW(p, L"%s\\MASTER\\Uskorit-Perenesti.ps1", root); return fsz(p) > 0; }
static int sameFile(const wchar_t *a, const wchar_t *b) {
    LONGLONG n = fsz(a); if (n <= 0 || n != fsz(b) || n > 16 * 1024 * 1024) return 0;
    HANDLE ha = CreateFileW(a, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_DELETE, NULL, OPEN_EXISTING, 0, NULL);
    HANDLE hb = CreateFileW(b, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_DELETE, NULL, OPEN_EXISTING, 0, NULL);
    int same = 0;
    if (ha != INVALID_HANDLE_VALUE && hb != INVALID_HANDLE_VALUE) {
        char *x = malloc((size_t)n), *y = malloc((size_t)n); DWORD r1 = 0, r2 = 0;
        if (x && y && ReadFile(ha, x, (DWORD)n, &r1, NULL) && ReadFile(hb, y, (DWORD)n, &r2, NULL) && r1 == r2 && r1 == (DWORD)n) same = !memcmp(x, y, (size_t)n);
        free(x); free(y);
    }
    if (ha != INVALID_HANDLE_VALUE) CloseHandle(ha); if (hb != INVALID_HANDLE_VALUE) CloseHandle(hb);
    return same;
}
static void say8(const char *kind, const wchar_t *text) {   // строка протокола от самой программы
    wchar_t w[1024]; wsprintfW(w, L"@@%S%s%s", kind, text ? L"\t" : L"", text ? text : L"");
    int n = WideCharToMultiByte(CP_UTF8, 0, w, -1, NULL, 0, NULL, NULL); char *s = malloc(n + 1);
    WideCharToMultiByte(CP_UTF8, 0, w, -1, s, n, NULL, NULL);
    PostMessageW(hwnd, WM_APP_LINE, 0, (LPARAM)s);
}
// Где флешка: сама программа на флешке, или ищем флешку с набором, или (флешки нет) временная папка
static void findHome(const wchar_t *me, int copySelf) {
    wchar_t dir[MAX_PATH], win[MAX_PATH], root[8], p[MAX_PATH];
    lstrcpynW(dir, me, MAX_PATH); wchar_t *sl = wcsrchr(dir, L'\\'); if (sl) *sl = 0;
    GetWindowsDirectoryW(win, MAX_PATH);
    // старый Master.exe внутри MASTER
    sl = wcsrchr(dir, L'\\');
    if (sl && !lstrcmpiW(sl + 1, L"MASTER")) { wchar_t up[MAX_PATH]; lstrcpynW(up, dir, (int)(sl - dir) + 1); if (hasKit(up)) { lstrcpynW(home, up, MAX_PATH); return; } }
    wsprintfW(root, L"%c:\\", dir[0]);
    if (dir[1] == L':' && towupper(dir[0]) != towupper(win[0])) {
        if (hasKit(dir)) { lstrcpynW(home, dir, MAX_PATH); return; }
        wchar_t r2[4] = { dir[0], L':', 0, 0 };
        if (GetDriveTypeW(root) == DRIVE_REMOVABLE) { lstrcpynW(home, r2, MAX_PATH); return; }
    }
    for (wchar_t c = L'D'; c <= L'Z'; c++) {
        if (towupper(c) == towupper(win[0])) continue;
        wchar_t r2[4] = { c, L':', 0, 0 }, rr[4] = { c, L':', L'\\', 0 }, lab[64] = L"";
        UINT dt = GetDriveTypeW(rr); if (dt != DRIVE_REMOVABLE && dt != DRIVE_FIXED) continue;
        int ok = hasKit(r2);
        if (!ok && dt == DRIVE_REMOVABLE && GetVolumeInformationW(rr, lab, 64, NULL, NULL, NULL, NULL, 0) && !lstrcmpiW(lab, L"Ventoy")) ok = 1;
        if (!ok) continue;
        lstrcpynW(home, r2, MAX_PATH);
        if (copySelf) { wsprintfW(p, L"%s\\Fleshka-Mastera.exe", home); if (lstrcmpiW(p, me) && !sameFile(p, me)) CopyFileW(me, p, FALSE); }
        return;
    }
    GetTempPathW(MAX_PATH, p); wsprintfW(home, L"%sfleshka-mastera-run", p); tempHome = 1;
    CreateDirectoryW(home, NULL);
}
static int readSmall(const wchar_t *p, char *buf, int cap) {
    HANDLE f = CreateFileW(p, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL); DWORD n = 0;
    if (f == INVALID_HANDLE_VALUE) { buf[0] = 0; return 0; }
    ReadFile(f, buf, cap - 1, &n, NULL); CloseHandle(f); buf[n] = 0; return (int)n;
}
static void writeSmall(const wchar_t *p, const char *t) {
    HANDLE f = CreateFileW(p, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL); DWORD n;
    if (f != INVALID_HANDLE_VALUE) { WriteFile(f, t, (DWORD)strlen(t), &n, NULL); CloseHandle(f); }
}
// Последний коммит ветки (маленький запрос). Пусто — не узнали (нет сети или лимит GitHub).
static void latestSha(const wchar_t *tmp, char *sha) {
    wchar_t f[MAX_PATH], url[256]; char buf[4096]; sha[0] = 0;
    wsprintfW(f, L"%s\\sha.json", tmp);
    wsprintfW(url, L"https://api.github.com/repos/Yompix/yompix.github.io/commits/master-usb?t=%lu", GetTickCount());
    if (URLDownloadToFileW(NULL, url, f, 0, NULL) != S_OK) return;
    readSmall(f, buf, sizeof buf); DeleteFileW(f);
    char *p = strstr(buf, "\"sha\""); if (!p) return; p = strchr(p + 5, '"'); if (!p) return; p++;
    int n = 0; while (n < 40 && ((p[n] >= '0' && p[n] <= '9') || (p[n] >= 'a' && p[n] <= 'f'))) n++;
    if (n == 40) { memcpy(sha, p, 40); sha[40] = 0; }
}
// Скачать ветку и положить на флешку. quiet — в фоне, пока работает меню. 1 обновил, 0 уже свежая, -1 не вышло.
static int doUpdate(const wchar_t *me, int quiet) {
    wchar_t tmp[MAX_PATH], zip[MAX_PATH], ex[MAX_PATH], src[MAX_PATH], url[512], cmd[4096], nw[MAX_PATH], tgt[MAX_PATH], old[MAX_PATH], shaF[MAX_PATH];
    char sha[48], have[64];
    GetTempPathW(MAX_PATH, tmp); lstrcatW(tmp, L"fleshka-mastera-upd");
    wsprintfW(cmd, L"cmd.exe /c rd /s /q \"%s\"", tmp); runHidden(cmd);
    CreateDirectoryW(tmp, NULL);
    wsprintfW(shaF, L"%s\\MASTER\\_kit-sha.txt", home);
    latestSha(tmp, sha);
    if (quiet && sha[0]) { readSmall(shaF, have, sizeof have); if (!strncmp(have, sha, 40)) { wsprintfW(cmd, L"cmd.exe /c rd /s /q \"%s\"", tmp); runHidden(cmd); return 0; } }
    wsprintfW(zip, L"%s\\kit.zip", tmp); wsprintfW(ex, L"%s\\x", tmp); CreateDirectoryW(ex, NULL);
    wsprintfW(url, L"https://codeload.github.com/Yompix/yompix.github.io/zip/refs/heads/master-usb?t=%lu", GetTickCount());
    int ok = -1;
    if (URLDownloadToFileW(NULL, url, zip, 0, NULL) == S_OK && fsz(zip) > 20000) {
        wsprintfW(cmd, L"tar.exe -xf \"%s\" -C \"%s\"", zip, ex);
        if (runHidden(cmd) == 0) {
            wsprintfW(src, L"%s\\yompix.github.io-master-usb", ex);
            if (hasKit(src)) {
                if (!quiet) say8("INFO", L"Скачал. Кладу на флешку (твои файлы не трогаю)...");
                wsprintfW(cmd, L"robocopy.exe \"%s\" \"%s\\.\" /E /R:2 /W:1 /NP /NFL /NDL /NJH /NJS /XF Fleshka-Mastera.exe README.md ПРОВЕРИТЬ_ПК.cmd ЭКРАН_МИГАЕТ.cmd СОБРАТЬ_ФЛЕШКУ.cmd", src, home);
                DWORD rc = runHidden(cmd);
                if (rc < 8 && hasKit(home)) ok = 1;
                wsprintfW(nw, L"%s\\Fleshka-Mastera.exe", src); wsprintfW(tgt, L"%s\\Fleshka-Mastera.exe", home);
                if (ok == 1 && tempHome) CopyFileW(fsz(nw) > 50000 ? nw : me, tgt, FALSE);   // чтобы «Собрать флешку» положил её и на флешку
                else if (ok == 1 && fsz(nw) > 50000 && !sameFile(nw, tgt)) {
                    if (!lstrcmpiW(tgt, me)) {
                        wsprintfW(old, L"%s\\Fleshka-Mastera.old", home); DeleteFileW(old);
                        if (MoveFileW(me, old)) { if (!CopyFileW(nw, tgt, FALSE)) MoveFileW(old, me); }
                    } else CopyFileW(nw, tgt, FALSE);
                }
                if (ok == 1 && sha[0]) writeSmall(shaF, sha);
            }
        }
    }
    wsprintfW(cmd, L"cmd.exe /c rd /s /q \"%s\"", tmp); runHidden(cmd);
    return ok;
}
// Весь медленный старт — здесь, не в окне: окно открывается сразу и не зависает
static DWORD WINAPI Starter(LPVOID arg) {
    const wchar_t *me = (const wchar_t *)arg;
    CoInitializeEx(NULL, COINIT_APARTMENTTHREADED);
    say8("CLEAR", NULL); say8("BANNER", L"запуск\t"); say8("SAY", L"Открываю меню…");
    findHome(me, startMode == 0);
    { wchar_t o[MAX_PATH]; lstrcpynW(o, me, MAX_PATH); wchar_t *d = wcsrchr(o, L'\\'); if (d) { lstrcpyW(d, L"\\Fleshka-Mastera.old"); DeleteFileW(o); } }
    if (startMode) { PostMessageW(hwnd, WM_APP_READY, (WPARAM)(10 + startMode), 0); return 0; }
    if (hasKit(home)) {
        PostMessageW(hwnd, WM_APP_READY, 2, 0);          // программа уже на флешке — меню сразу
        int r = doUpdate(me, 1);                          // свежую версию проверяю тихо, в фоне
        PostMessageW(hwnd, WM_APP_UPD, (WPARAM)r, 0);
        return 0;
    }
    updating = 1;
    say8("SAY", L"Первый запуск: скачиваю программу с GitHub");
    if (tempHome) say8("INFO", L"Флешки с программой не вижу — работаю без неё, на ПК ничего не оставлю.");
    else { wchar_t w[300]; wsprintfW(w, L"Флешка: %s", home); say8("INFO", w); }
    int r = doUpdate(me, 0);
    if (r == 1) say8("GOOD", L"на флешке самая свежая версия");
    PostMessageW(hwnd, WM_APP_READY, r == 1 ? 1 : (WPARAM)-1, 0);
    return 0;
}

int WINAPI wWinMain(HINSTANCE inst, HINSTANCE prev, PWSTR cmdLine, int show) {
    (void)prev;
    ULONG_PTR tok; GpInput gi = { 1, NULL, FALSE, FALSE }; GdiplusStartup(&tok, &gi, NULL);
    WNDCLASSEXW wc; memset(&wc, 0, sizeof wc); wc.cbSize = sizeof wc; wc.lpfnWndProc = WndProc; wc.hInstance = inst;
    wc.hCursor = LoadCursor(NULL, IDC_ARROW); wc.lpszClassName = L"FleshkaMastera";
    wc.hIcon = LoadIconW(inst, MAKEINTRESOURCEW(1)); wc.hIconSm = wc.hIcon;
    RegisterClassExW(&wc);
    HDC sdc = GetDC(NULL); dpi = GetDeviceCaps(sdc, LOGPIXELSY); ReleaseDC(NULL, sdc);
    int ww = S(1040), wh = S(740);
    RECT wa; SystemParametersInfoW(SPI_GETWORKAREA, 0, &wa, 0);
    if (ww > wa.right - wa.left) ww = wa.right - wa.left; if (wh > wa.bottom - wa.top) wh = wa.bottom - wa.top;
    hwnd = CreateWindowExW(0, wc.lpszClassName, L"Флешка мастера", WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
        wa.left + (wa.right - wa.left - ww) / 2, wa.top + (wa.bottom - wa.top - wh) / 2, ww, wh, NULL, NULL, inst, NULL);
    // тёмная рамка окна на Windows 10/11 (если не поддерживается — ничего страшного)
    HMODULE dw = LoadLibraryW(L"dwmapi.dll");
    if (dw) { typedef HRESULT (WINAPI *DS)(HWND, DWORD, LPCVOID, DWORD); DS f = (DS)GetProcAddress(dw, "DwmSetWindowAttribute"); BOOL on = TRUE; if (f) { if (f(hwnd, 20, &on, sizeof on) != S_OK) f(hwnd, 19, &on, sizeof on); } }
    ShowWindow(hwnd, show); UpdateWindow(hwnd);
    static wchar_t me[MAX_PATH]; GetModuleFileNameW(NULL, me, MAX_PATH);
    if (cmdLine && wcsstr(cmdLine, L"/ekranafter")) startMode = 1;
    else if (cmdLine && wcsstr(cmdLine, L"/ekran")) startMode = 2;
    else if (cmdLine && wcsstr(cmdLine, L"/zamer")) startMode = 3;
    setBusy(); CloseHandle(CreateThread(NULL, 0, Starter, me, 0, NULL));
    MSG msg;
    while (GetMessageW(&msg, NULL, 0, 0) > 0) { TranslateMessage(&msg); DispatchMessageW(&msg); }
    return 0;
}
