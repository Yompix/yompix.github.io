// Tunevo — окно программы. Вся проверенная логика ремонта работает внутри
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

// ---------- цвета: светлый спокойный вид, как Параметры Windows 11 ----------
#define C_BG      RGB(243, 243, 243)
#define C_CARD    RGB(251, 251, 251)
#define C_CARDH   RGB(246, 246, 246)
#define C_LINE    RGB(229, 229, 229)
#define C_SEP     RGB(236, 236, 236)
#define C_TEXT    RGB(26, 26, 26)
#define C_SOFT    RGB(96, 96, 96)
#define C_DIM     RGB(160, 160, 160)
#define C_ACC     RGB(0, 95, 184)
#define C_ACCH    RGB(24, 114, 200)
#define C_ACC2    RGB(0, 150, 190)
#define C_ACCT    RGB(232, 241, 251)
#define C_GOOD    RGB(15, 123, 15)
#define C_WARN    RGB(157, 93, 0)
#define C_BADC    RGB(196, 43, 28)
#define C_NAVH    RGB(235, 235, 235)
#define C_NAVA    RGB(229, 229, 229)
#define C_WHITE   RGB(255, 255, 255)

static COLORREF mix(COLORREF a, COLORREF b, int pct) {   // pct — сколько взять от b
    return RGB((GetRValue(a) * (100 - pct) + GetRValue(b) * pct) / 100, (GetGValue(a) * (100 - pct) + GetGValue(b) * pct) / 100, (GetBValue(a) * (100 - pct) + GetBValue(b) * pct) / 100);
}
static COLORREF tint(COLORREF c) { return mix(C_WHITE, c, 11); }
// цвета консоли движка → читаемые на светлом фоне
static const struct { const wchar_t *n; COLORREF c; } conTab[16] = {
    {L"Black", RGB(26,26,26)}, {L"DarkBlue", RGB(0,84,166)}, {L"DarkGreen", RGB(15,123,15)}, {L"DarkCyan", RGB(0,118,140)},
    {L"DarkRed", RGB(196,43,28)}, {L"DarkMagenta", RGB(135,60,170)}, {L"DarkYellow", RGB(157,93,0)}, {L"Gray", RGB(96,96,96)},
    {L"DarkGray", RGB(128,128,128)}, {L"Blue", RGB(0,95,184)}, {L"Green", RGB(16,124,16)}, {L"Cyan", RGB(0,118,140)},
    {L"Red", RGB(196,43,28)}, {L"Magenta", RGB(135,60,170)}, {L"Yellow", RGB(157,93,0)}, {L"White", RGB(26,26,26)} };
static COLORREF conColor(const wchar_t *n, COLORREF def) {
    if (!n || !*n) return def;
    for (int i = 0; i < 16; i++) if (!_wcsicmp(n, conTab[i].n)) return conTab[i].c;
    return def;
}
static COLORREF conBg(const wchar_t *n) {   // фон отрезка — светлый оттенок того же цвета
    if (!n || !*n) return C_SEP;
    if (!_wcsicmp(n, L"Black") || !_wcsicmp(n, L"White") || !_wcsicmp(n, L"Gray") || !_wcsicmp(n, L"DarkGray")) return C_SEP;
    return mix(C_WHITE, conColor(n, C_SOFT), 16);
}

// ---------- содержимое ----------
enum { T_SECTION = 1, T_ITEM, T_SAY, T_INFO, T_GOOD, T_BAD, T_BIG, T_TEXT, T_RAW, T_ANSWER, T_PROG, T_RES, T_FIX };
typedef struct { wchar_t *t; COLORREF fg; COLORREF bg; int hasBg; } Seg;
typedef struct { int type; wchar_t *a, *b, *c; COLORREF col; int flag; Seg *seg; int nseg, cseg; RECT rc; int v, mx; } Block;
static Block *blk; static int nblk, cblk;
static int openText = -1, liveRaw = -1, progIdx = -1;
static RECT *grp; static int ngrp, cgrp;          // карточки, в которые собраны строки текста
static int progV, progM; static wchar_t progLabel[256], updNote[160], busyLabel[256];   // busyLabel — что программа делает сейчас (последний заголовок)
static int relayPending, startMode, haveIcons;
// ---- своё окно: меню слева и главный экран рисует сама программа ----
static int screen = 1, sideW, hoverNav = -1, activeNav = -1, initRunning, pendingNav = -1, hoverHot = -1;
typedef struct { const wchar_t *label, *icon, *action, *hint; COLORREF col; const wchar_t *group; } Nav;
static const Nav nav[] = {
    { L"Этот ПК", L"\xE7F8", L"check", L"Сведения и проверка", RGB(0, 103, 192), NULL },
    { L"Замер скорости", L"\xEC4A", L"zamer", L"Сколько секунд было и стало", RGB(202, 80, 16), L"Скорость и экран" },
    { L"Мигает экран", L"\xE7F4", L"ekran", L"Найдёт причину и уберёт", RGB(135, 100, 184), NULL },
    { L"Что внутри ПК", L"\xE950", L"hw", L"Процессор, память, диски", RGB(0, 140, 170), L"Железо и диски" },
    { L"Что докупить", L"\xE7BF", L"upgrade", L"Апгрейд и цены сегодня", RGB(194, 57, 179), NULL },
    { L"Диски и перенос", L"\xEDA2", L"disks", L"Перенос игр, буквы дисков", RGB(0, 99, 177), NULL },
    { L"Драйверы и программы", L"\xE896", L"install", L"После установки Windows", RGB(0, 130, 114), L"Установка" },
    { L"Флешка", L"\xE88E", L"stick", L"Всё ли скачано на флешку", RGB(0, 120, 212), NULL },
    { L"Отменить исправления", L"\xE7A7", L"undo", L"Уберёт то, что меняла Tunevo", RGB(96, 96, 96), NULL } };
#define NNAV ((int)(sizeof nav / sizeof nav[0]))
#define NAV_UNDO (NNAV - 1)
static int navOf(const wchar_t *a) { for (int i = 0; i < NNAV; i++) if (nav[i].action && !wcscmp(nav[i].action, a)) return i; return 0; }

static RECT navR[16];
typedef struct { RECT r; int nav; } Hot;
static Hot hot[24]; static int nhot;
static wchar_t pcWin[160], pcCpu[160], pcRam[80], pcDisk[80]; static int pcRamPct, pcDiskPct, pcRamGb, pcDiskFree, pcDiskTot; static wchar_t pcSysDrive;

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
static HFONT fTitle, fSub, fBody, fBold, fSmall, fMono, fKey, fBtn, fSect, fBig, fIcon, fIconBig, fHero, fCardT, fIconMid, fLogo, fIconSm, fTiny;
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
static void clearAll(void) { busyLabel[0] = 0; for (int i = 0; i < nblk; i++) freeBlock(&blk[i]); nblk = 0; openText = liveRaw = progIdx = -1; progM = 0; scrollY = 0; }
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
    HFONT all[] = { fTitle, fSub, fBody, fBold, fSmall, fMono, fKey, fBtn, fSect, fBig, fIcon, fIconBig, fHero, fCardT, fIconMid, fLogo, fIconSm, fTiny };
    for (int i = 0; i < 18; i++) if (all[i]) DeleteObject(all[i]);
    const wchar_t *ic = fontExists(L"Segoe Fluent Icons") ? L"Segoe Fluent Icons" : fontExists(L"Segoe MDL2 Assets") ? L"Segoe MDL2 Assets" : NULL;
    const wchar_t *tx = fontExists(L"Segoe UI Variable Text") ? L"Segoe UI Variable Text" : L"Segoe UI";
    const wchar_t *dp = fontExists(L"Segoe UI Variable Display") ? L"Segoe UI Variable Display" : L"Segoe UI";
    haveIcons = ic != NULL;
    fIcon = mkFont(16, 400, ic ? ic : tx); fIconMid = mkFont(20, 400, ic ? ic : tx); fIconBig = mkFont(30, 400, ic ? ic : tx); fIconSm = mkFont(12, 400, ic ? ic : tx);
    fHero = mkFont(19, 700, dp); fLogo = mkFont(19, 800, dp); fTitle = mkFont(28, 600, dp); fCardT = mkFont(19, 600, dp);
    fSub = mkFont(13, 400, tx); fBody = mkFont(14, 400, tx); fBold = mkFont(14, 600, tx); fSmall = mkFont(12, 400, tx); fTiny = mkFont(12, 700, tx);
    fMono = mkFont(13, 400, L"Consolas"); fKey = mkFont(16, 700, tx); fBtn = mkFont(14, 600, tx); fSect = mkFont(15, 600, dp); fBig = mkFont(16, 600, dp);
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
        addSeg(&blk[openText], p, conColor(fg, C_TEXT), conBg(bg), bg && *bg);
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
    else if (!wcscmp(k, L"SECTION")) { Block *b = addBlock(T_SECTION); b->a = wdup(F(1)); lstrcpynW(busyLabel, F(1), 256); }
    else if (!wcscmp(k, L"ITEM")) { Block *b = addBlock(T_ITEM); b->a = wdup(F(1)); b->b = wdup(F(2)); b->c = wdup(F(4)); b->flag = !wcscmp(F(3), L"Green") ? 1 : !wcscmp(F(3), L"DarkGray") ? 2 : 0; }
    else if (!wcscmp(k, L"PROGRESS")) {
        int v = _wtoi(F(1)), mx = _wtoi(F(2)); if (mx <= 0) mx = 1; if (v > mx) v = mx;
        Block *b = progIdx >= 0 && progIdx < nblk && blk[progIdx].type == T_PROG ? &blk[progIdx] : NULL;
        if (!b) { b = addBlock(T_PROG); progIdx = nblk - 1; }
        free(b->a); b->a = wdup(F(3)); b->v = v; b->mx = mx;
        progV = v; progM = v < mx ? mx : 0; lstrcpynW(progLabel, F(3), 256);
        if (v >= mx) progIdx = -1;
    }
    else if (!wcscmp(k, L"SAY")) { Block *b = addBlock(T_SAY); b->a = wdup(F(1)); lstrcpynW(busyLabel, F(1), 256); }
    else if (!wcscmp(k, L"INFO")) {
        Block *b = addBlock(T_INFO); b->a = wdup(F(1));
        const wchar_t *c = wcsstr(b->a, L": ");   // «Память: 8 ГБ» — показываю строкой таблицы
        if (c && c - b->a >= 2 && c - b->a <= 26 && c[2] && !wcschr(b->a, L'\n')) {
            int ok = 1; for (const wchar_t *q = b->a; q < c; q++) if (*q == L'.' || *q == L'!' || *q == L'?') ok = 0;
            if (ok) { b->flag = 1; b->b = malloc((c - b->a + 1) * sizeof(wchar_t)); lstrcpynW(b->b, b->a, (int)(c - b->a) + 1); b->c = wdup(c + 2); }
        }
    }
    else if (!wcscmp(k, L"RESULT")) { Block *b = addBlock(T_RES); b->v = _wtoi(F(1)); b->a = wdup(F(2)); }
    else if (!wcscmp(k, L"FIX")) { Block *b = addBlock(T_FIX); b->v = _wtoi(F(1)); b->a = wdup(F(2)); b->c = wdup(F(3)); b->flag = wcscmp(F(4), L"0") ? 1 : 0; }
    else if (!wcscmp(k, L"GOOD")) { Block *b = addBlock(T_GOOD); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"BAD")) { Block *b = addBlock(T_BAD); b->a = wdup(F(1)); }
    else if (!wcscmp(k, L"BIG")) { Block *b = addBlock(T_BIG); b->a = wdup(F(1)); b->col = conColor(F(2), C_ACC); }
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
        if (m == M_CHOOSE) lstrcpynW(prompt, L"Выбери, что сделать", 2048); else if (m == M_PAUSE) lstrcpynW(prompt, *F(2) ? F(2) : L"Готово. Можно посмотреть результат выше.", 2048); else lstrcpynW(prompt, F(1), 2048);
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
    int pad = S(28), bh = S(34), x = W - pad;
    if (screen == 0) { barH = 0; ShowWindow(hEdit, SW_HIDE); ReleaseDC(hwnd, dc); return; }
    SelectObject(dc, fBtn);
    for (int i = nbtn - 1; i >= 0; i--) {
        SIZE sz; GetTextExtentPoint32W(dc, btn[i].label, lstrlenW(btn[i].label), &sz);
        int bw = sz.cx + S(40); if (bw < S(120)) bw = S(120);
        btn[i].r.right = x; btn[i].r.left = x - bw; x -= bw + S(8);
    }
    int textW = x - sideW - pad - S(12); if (mode == M_INPUT) textW = (W - sideW - 2 * pad) / 2 - S(10);
    int th = 0;
    if (mode == M_BUSY) barH = S(56);
    else {
        th = textH(dc, fBold, prompt, textW > S(100) ? textW : S(100));
        if (mode == M_ASKT) th += S(22);
        barH = th + S(36); if (barH < S(72)) barH = S(72);
        if (barH > H / 3) barH = H / 3;
    }
    int top = H - barH;
    for (int i = 0; i < nbtn; i++) { btn[i].r.top = top + (barH - bh) / 2; btn[i].r.bottom = btn[i].r.top + bh; }
    if (mode == M_INPUT && nbtn) {
        int ex = sideW + pad + textW + S(10), ew = btn[0].r.left - S(12) - ex;
        MoveWindow(hEdit, ex + S(12), top + (barH - S(22)) / 2, ew - S(24), S(22), TRUE);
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
    int pad = S(28), x0 = sideW + pad, w0 = W - sideW - 2 * pad, y = headH + S(4);
    int cols = w0 > S(900) ? 3 : w0 > S(560) ? 2 : 1, gap = S(8), tw = (w0 - gap * (cols - 1)) / cols, col = 0, th = S(68);
    int gx = S(20), inG = 0, gTop = 0;
    ngrp = 0;
    for (int i = 0; i < nblk; i++) {
        Block *b = &blk[i]; int h = 0, x = x0, bw = w0, w = w0;
        if (b->type != T_ITEM && col) { col = 0; y += th + gap; }
        int ln = isLine(b, inG);
        if (ln && !inG) { inG = 1; y += S(6); gTop = y; y += S(12); }
        if (!ln && inG) { inG = 0; y += S(12); addGrp(x0, gTop, w0, y); y += S(4); }
        if (inG) { x = x0 + gx; bw = w = w0 - 2 * gx; }
        switch (b->type) {
        case T_SECTION: y += S(20); h = S(26); y += 0; break;
        case T_ITEM: {
            if (b->flag == 1) {   // главная плитка — на всю ширину
                if (col) { col = 0; y += th + gap; }
                b->rc.left = x0; b->rc.top = y; b->rc.right = x0 + w0; b->rc.bottom = y + S(84); y += S(84) + gap; continue;
            }
            x = x0 + col * (tw + gap); bw = tw;
            b->rc.left = x; b->rc.top = y; b->rc.right = x + bw; b->rc.bottom = y + th;
            if (++col >= cols) { col = 0; y += th + gap; }
            continue; }
        case T_PROG: y += S(8); h = S(62); break;
        case T_SAY: y += S(12); h = textH(dc, fBig, b->a, w) + S(6); break;
        case T_INFO:
            if (b->flag == 1) { int kh = textH(dc, fBold, b->c, w - S(210)); h = (kh < S(22) ? S(22) : kh) + S(12); }
            else h = textH(dc, fBody, b->a, w - S(20)) + S(6);
            break;
        case T_RES: h = textH(dc, fBody, b->a, w - S(36)); if (h < S(22)) h = S(22); h += S(18); break;
        case T_FIX: h = textH(dc, fBold, b->a, w - S(44)) + (b->c && *b->c ? S(18) : 0); if (h < S(22)) h = S(22); h += S(20); break;
        case T_GOOD: case T_BAD: h = textH(dc, fBody, b->a, w - S(32)); if (h < S(22)) h = S(22); h += S(8); break;
        case T_BIG: y += S(8); h = S(38); break;
        case T_ANSWER: y += S(4); h = textH(dc, fSmall, b->a, w - S(220)); if (h < S(28)) h = S(28); h += S(12); break;
        case T_RAW: h = textH(dc, fMono, b->a, w); break;
        case T_TEXT: {
            if (!b->nseg) { h = S(8); break; }
            SelectObject(dc, fMono); SIZE sz; int tot = 0;
            for (int k = 0; k < b->nseg; k++) { GetTextExtentPoint32W(dc, b->seg[k].t, lstrlenW(b->seg[k].t), &sz); tot += sz.cx; }
            TEXTMETRICW tm; GetTextMetricsW(dc, &tm); h = tm.tmHeight + S(3);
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
static void hline(HDC dc, int x1, int x2, int y, COLORREF c) { RECT r = { x1, y, x2, y + 1 }; HBRUSH b = CreateSolidBrush(c); FillRect(dc, &r, b); DeleteObject(b); }
static void fillR(HDC dc, RECT r, COLORREF c) { HBRUSH b = CreateSolidBrush(c); FillRect(dc, &r, b); DeleteObject(b); }
static void card(HDC dc, RECT r, COLORREF fill, COLORREF line) { fillRound(dc, r, S(8), fill); strokeRound(dc, r, S(8), line, 1.0f); }
static void glyph(HDC dc, HFONT f, COLORREF c, const wchar_t *g, const wchar_t *alt, RECT r) {
    drawText(dc, haveIcons ? f : fTiny, c, haveIcons ? g : alt, r, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
}
// круглый значок состояния: 0 в порядке, 1 совет, 2 важно, 3 критично
static void statusIcon(HDC dc, int x, int y, int d, int lv) {
    static const COLORREF c[] = { C_GOOD, C_ACC, C_WARN, C_BADC };
    if (lv < 0) lv = 0; if (lv > 3) lv = 3;
    fillCircle(dc, x, y, d, c[lv]); RECT r = { x, y, x + d, y + d };
    if (lv == 0) glyph(dc, fIconSm, C_WHITE, L"\xE73E", L"\x2713", r);
    else drawText(dc, fTiny, C_WHITE, lv == 1 ? L"i" : L"!", r, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
}
static void checkbox(HDC dc, int x, int y, int on, int hov) {
    int d = S(20); RECT r = { x, y, x + d, y + d };
    if (on) { fillRound(dc, r, S(4), hov ? C_ACCH : C_ACC); glyph(dc, fIconSm, C_WHITE, L"\xE73E", L"\x2713", r); }
    else { fillRound(dc, r, S(4), hov ? RGB(240, 240, 240) : C_WHITE); strokeRound(dc, r, S(4), RGB(134, 134, 134), 1.0f); }
}
static void button(HDC dc, RECT r, const wchar_t *t, int primary, int hov) {
    if (primary) fillRound(dc, r, S(4), hov ? C_ACCH : C_ACC);
    else { fillRound(dc, r, S(4), hov ? RGB(246, 246, 246) : C_WHITE); strokeRound(dc, r, S(4), RGB(209, 209, 209), 1.0f); }
    drawText(dc, fBtn, primary ? C_WHITE : C_TEXT, t, r, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
}
static void bar(HDC dc, RECT tk, int pct) {
    fillRound(dc, tk, S(2), C_LINE);
    if (pct < 0) return; if (pct > 100) pct = 100;
    COLORREF c = pct >= 90 ? C_BADC : pct >= 75 ? C_WARN : C_ACC;
    RECT fl = tk; fl.right = tk.left + (tk.right - tk.left) * pct / 100; if (fl.right > fl.left + S(4)) fillRound(dc, fl, S(2), c);
}
static void drawBlocks(HDC dc) {
    int top = headH, bot = H - barH;
    HRGN rg = CreateRectRgn(sideW, top, W, bot); SelectClipRgn(dc, rg);
    for (int i = 0; i < ngrp; i++) {
        RECT r = grp[i]; OffsetRect(&r, 0, -scrollY); if (r.bottom < top || r.top > bot) continue;
        card(dc, r, C_CARD, C_LINE);
    }
    for (int i = 0; i < nblk; i++) {
        Block *b = &blk[i]; RECT r = b->rc; OffsetRect(&r, 0, -scrollY);
        if (r.bottom < top || r.top > bot) continue;
        int lastInG = (i + 1 >= nblk) || !isLine(&blk[i + 1], 1) || blk[i + 1].type == T_TEXT || blk[i + 1].type == T_RAW;
        switch (b->type) {
        case T_SECTION: drawText(dc, fSect, C_TEXT, b->a, r, DT_SINGLELINE | DT_BOTTOM | DT_END_ELLIPSIS); break;
        case T_ITEM: {
            int hov = (hoverTile == i) && (mode == M_CHOOSE || mode == M_INPUT), hero = b->flag == 1, dim = b->flag == 2;
            if (hero) card(dc, r, hov ? RGB(220, 234, 249) : C_ACCT, RGB(196, 220, 244));
            else card(dc, r, hov ? C_CARDH : C_CARD, hov ? RGB(208, 208, 208) : C_LINE);
            int d = hero ? S(48) : S(38), my = r.top + (r.bottom - r.top - d) / 2;
            RECT kr = { r.left + S(16), my, r.left + S(16) + d, my + d };
            if (hero) gradRound(dc, kr, S(10), C_ACC, C_ACC2); else fillRound(dc, kr, S(8), dim ? C_SEP : C_ACCT);
            COLORREF icc = hero ? C_WHITE : dim ? C_DIM : C_ACC;
            if (haveIcons) drawText(dc, hero ? fIconBig : fIconMid, icc, tileIcon(b->a, b->b), kr, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            else drawText(dc, fKey, icc, b->a, kr, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            RECT cv = { r.right - S(40), r.top, r.right - S(14), r.bottom };
            if (haveIcons) drawText(dc, fIconSm, C_SOFT, L"\xE76C", cv, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
            RECT tr = { kr.right + S(14), r.top, cv.left - S(4), r.bottom };
            HFONT tf = hero ? fCardT : fBody; int lh = hero ? S(26) : S(20); COLORREF tc = dim ? C_SOFT : C_TEXT;
            if (b->c && *b->c) {
                int blockH = lh + S(18), ty = r.top + (r.bottom - r.top - blockH) / 2;
                RECT t1 = { tr.left, ty, tr.right, ty + lh }; drawText(dc, tf, tc, b->b, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
                RECT t2 = { tr.left, ty + lh, tr.right, ty + lh + S(18) }; drawText(dc, fSmall, C_SOFT, b->c, t2, DT_SINGLELINE | DT_END_ELLIPSIS);
            } else drawText(dc, tf, tc, b->b, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_PROG: {
            card(dc, r, C_CARD, C_LINE);
            wchar_t n[64]; if (b->v >= b->mx) lstrcpyW(n, L"готово"); else wsprintfW(n, L"%d из %d", b->v, b->mx);
            RECT t1 = { r.left + S(20), r.top + S(12), r.right - S(110), r.top + S(34) }; drawText(dc, fBold, C_TEXT, b->a, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
            RECT t2 = { r.right - S(130), r.top + S(12), r.right - S(20), r.top + S(34) }; drawText(dc, fSmall, b->v >= b->mx ? C_GOOD : C_SOFT, n, t2, DT_SINGLELINE | DT_VCENTER | DT_RIGHT);
            RECT tk = { r.left + S(20), r.bottom - S(18), r.right - S(20), r.bottom - S(14) };
            fillRound(dc, tk, S(2), C_LINE);
            RECT fl = tk; fl.right = tk.left + (int)((long long)(tk.right - tk.left) * b->v / b->mx); if (fl.right > fl.left + S(4)) fillRound(dc, fl, S(2), C_ACC);
            break; }
        case T_SAY: drawText(dc, fBig, C_TEXT, b->a, r, DT_WORDBREAK | DT_EDITCONTROL); break;
        case T_RES: {
            statusIcon(dc, r.left, r.top + S(8), S(20), b->v);
            RECT tr = r; tr.left += S(34); tr.top += S(9); drawText(dc, fBody, C_TEXT, b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            if (!lastInG) hline(dc, r.left + S(34), r.right, r.bottom - 1, C_SEP);
            break; }
        case T_FIX: {
            int live = mode == M_CHECK && !b->mx, hv = live && hoverTile == i;
            if (hv) { RECT row = r; InflateRect(&row, S(10), 0); row.top += S(2); row.bottom -= S(2); fillRound(dc, row, S(6), RGB(243, 243, 243)); }
            checkbox(dc, r.left, r.top + S(10), b->flag, hv);
            RECT tr = r; tr.left += S(34); tr.top += S(10);
            drawText(dc, fBold, b->flag ? C_TEXT : C_SOFT, b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            if (b->c && *b->c) { RECT nr = r; nr.left += S(34); nr.top = r.bottom - S(28); nr.bottom = r.bottom - S(8); drawText(dc, fSmall, C_WARN, b->c, nr, DT_SINGLELINE | DT_END_ELLIPSIS); }
            if (!lastInG) hline(dc, r.left + S(34), r.right, r.bottom - 1, C_SEP);
            break; }
        case T_INFO: {
            if (b->flag == 1) {
                RECT kr = r; kr.right = kr.left + S(190); kr.top += S(5); drawText(dc, fBody, C_SOFT, b->b, kr, DT_SINGLELINE | DT_END_ELLIPSIS);
                RECT vr = r; vr.left += S(210); vr.top += S(5); drawText(dc, fBold, C_TEXT, b->c, vr, DT_WORDBREAK | DT_EDITCONTROL);
                if (!lastInG) hline(dc, r.left, r.right, r.bottom - 1, C_SEP);
                break;
            }
            fillCircle(dc, r.left + S(2), r.top + S(8), S(5), C_DIM);
            RECT tr = r; tr.left += S(18); drawText(dc, fBody, RGB(64, 64, 64), b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            break; }
        case T_GOOD: case T_BAD: {
            statusIcon(dc, r.left, r.top + S(1), S(20), b->type == T_GOOD ? 0 : 2);
            RECT tr = r; tr.left += S(32); tr.top += S(1); drawText(dc, fBody, C_TEXT, b->a, tr, DT_WORDBREAK | DT_EDITCONTROL);
            break; }
        case T_BIG: {
            SIZE sz; SelectObject(dc, fBig); GetTextExtentPoint32W(dc, b->a, lstrlenW(b->a), &sz);
            RECT pr = { r.left, r.top, r.left + sz.cx + S(36), r.bottom }; if (pr.right > r.right) pr.right = r.right;
            fillRound(dc, pr, S(19), tint(b->col)); drawText(dc, fBig, b->col, b->a, pr, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_ANSWER: {
            RECT cr = r; cr.bottom -= S(4); fillRound(dc, cr, S(6), RGB(236, 236, 236));
            RECT q = cr; q.left += S(14); q.right -= S(190); q.top += S(7);
            drawText(dc, fSmall, C_SOFT, b->a, q, DT_WORDBREAK | DT_EDITCONTROL);
            SIZE sz; SelectObject(dc, fBold); GetTextExtentPoint32W(dc, b->b, lstrlenW(b->b), &sz);
            int pw = sz.cx + S(28); if (pw > S(180)) pw = S(180);
            int py = cr.top + (cr.bottom - cr.top - S(26)) / 2;
            RECT pr = { cr.right - S(8) - pw, py, cr.right - S(8), py + S(26) };
            fillRound(dc, pr, S(13), C_ACC); drawText(dc, fBold, C_WHITE, b->b, pr, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
            break; }
        case T_RAW: drawText(dc, fMono, C_SOFT, b->a, r, DT_WORDBREAK | DT_EDITCONTROL); break;
        case T_TEXT: {
            int x = r.left; SelectObject(dc, fMono);
            if (b->flag) { RECT tr = r; for (int k = 0; k < b->nseg; k++) { int hh = textH(dc, fMono, b->seg[k].t, r.right - r.left); RECT sr = tr; sr.bottom = sr.top + hh; drawText(dc, fMono, b->seg[k].fg, b->seg[k].t, sr, DT_WORDBREAK | DT_EDITCONTROL); tr.top += hh; } break; }
            for (int k = 0; k < b->nseg; k++) {
                SIZE sz; SelectObject(dc, fMono); GetTextExtentPoint32W(dc, b->seg[k].t, lstrlenW(b->seg[k].t), &sz);
                RECT sr = { x, r.top, x + sz.cx, r.bottom - S(3) };
                if (b->seg[k].hasBg) { RECT br = sr; InflateRect(&br, S(2), 0); fillRound(dc, br, S(4), b->seg[k].bg); }
                drawText(dc, fMono, b->seg[k].fg, b->seg[k].t, sr, DT_SINGLELINE | DT_VCENTER);
                x += sz.cx;
            }
            break; }
        }
    }
    SelectClipRgn(dc, NULL); DeleteObject(rg);
    int view = bot - top;
    if (contentH > view) {
        int th = view * view / contentH; if (th < S(30)) th = S(30);
        int ty = top + (view - th) * scrollY / (contentH - view);
        RECT sb = { W - S(7), ty + S(4), W - S(4), ty + th - S(4) }; fillRound(dc, sb, S(2), RGB(160, 160, 160));
    }
}
static void drawHeader(HDC dc) {
    RECT h = { sideW, 0, W, headH }; fillR(dc, h, C_BG);
    int pad = S(28), x = sideW + pad, pillW = 0;
    if (stickState && screen == 1 && activeNav >= 0 && activeNav < NNAV && nav[activeNav].action && !wcscmp(nav[activeNav].action, L"stick")) {   // состояние флешки — только на странице «Флешка»
        SIZE sz; SelectObject(dc, fSmall); GetTextExtentPoint32W(dc, stickText, lstrlenW(stickText), &sz);
        int maxW = (W - sideW) / 3; pillW = sz.cx + S(40); if (pillW > maxW) pillW = maxW;
        RECT pr = { W - pad - pillW, S(30), W - pad, S(30) + S(30) };
        card(dc, pr, C_CARD, C_LINE);
        fillCircle(dc, pr.left + S(12), pr.top + S(11), S(8), stickState == 1 ? C_GOOD : C_WARN);
        RECT tr = pr; tr.left += S(28); tr.right -= S(10); drawText(dc, fSmall, C_SOFT, stickText, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    }
    const wchar_t *title = screen == 0 ? L"Этот ПК" : activeNav == 0 ? L"Проверка ПК" : (activeNav > 0 && activeNav < NNAV) ? nav[activeNav].label : L"Tunevo";
    RECT t1 = { x, S(20), W - pad - pillW - S(12), S(20) + S(42) }; drawText(dc, fTitle, C_TEXT, title, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    wchar_t sub[1100]; sub[0] = 0; COLORREF sc = C_SOFT;
    if (*updNote) { lstrcpynW(sub, updNote, 160); sc = C_ACC; }
    else if (screen == 1) {
        if (*subTitle && lstrcmpiW(subTitle, title)) lstrcpynW(sub, subTitle, 512);
        if (*pcLine) { if (*sub) lstrcatW(sub, L"  \x00B7  "); wcsncat(sub, pcLine, 560); }
    }
    RECT t2 = { x, S(62), W - pad - pillW - S(12), S(62) + S(20) }; drawText(dc, fSub, sc, sub, t2, DT_SINGLELINE | DT_END_ELLIPSIS);
}
static void drawBar(HDC dc) {
    if (screen == 0 || barH <= 0) return;
    int top = H - barH, pad = sideW + S(28);
    RECT b = { sideW, top, W, H }; fillR(dc, b, C_CARD); hline(dc, sideW, W, top, C_LINE);
    if (mode == M_BUSY) {
        int mid = sideW + (W - sideW) * 55 / 100;
        wchar_t s[320];
        if (progM > 0) wsprintfW(s, L"%s  \x00B7  %d из %d", progLabel, progV, progM);
        else if (initRunning && pendingNav >= 0) wsprintfW(s, L"Навожу порядок на флешке, потом открою «%s»\x2026", pendingNav ? nav[pendingNav].label : L"Проверка ПК");
        else if (!engineAlive) lstrcpyW(s, L"Открываю\x2026");
        else if (*busyLabel) { lstrcpynW(s, busyLabel, 300); int n = lstrlenW(s); while (n && (s[n - 1] == L'.' || s[n - 1] == L':' || s[n - 1] == L' ' || s[n - 1] == 0x2026)) s[--n] = 0; lstrcatW(s, L"\x2026"); }
        else lstrcpyW(s, L"Работаю\x2026");
        RECT tr = { pad, top, mid - S(20), H }; drawText(dc, fBold, C_TEXT, s, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        RECT tk = { mid, top + barH / 2 - S(2), W - S(28), top + barH / 2 + S(2) }; fillRound(dc, tk, S(2), C_LINE);
        if (progM > 0) { RECT fl = tk; fl.right = tk.left + (int)((long long)(tk.right - tk.left) * progV / progM); if (fl.right > fl.left + S(4)) fillRound(dc, fl, S(2), C_ACC); }
        else {
            int tw = tk.right - tk.left, sw = tw / 4, pos = (anim * S(5)) % (tw + sw) - sw;
            RECT seg = { tk.left + pos, tk.top, tk.left + pos + sw, tk.bottom }; if (seg.left < tk.left) seg.left = tk.left; if (seg.right > tk.right) seg.right = tk.right;
            if (seg.right > seg.left + S(4)) fillRound(dc, seg, S(2), C_ACC);
        }
        return;
    }
    int textR = nbtn ? btn[0].r.left - S(16) : W - S(28);
    if (mode == M_INPUT) {
        textR = pad + (W - sideW - 2 * S(28)) / 2 - S(10);
        RECT er; GetWindowRect(hEdit, &er); MapWindowPoints(NULL, hwnd, (POINT *)&er, 2); InflateRect(&er, S(10), S(7));
        fillRound(dc, er, S(4), C_WHITE); strokeRound(dc, er, S(4), RGB(209, 209, 209), 1.0f);
        RECT ul = { er.left + S(1), er.bottom - S(2), er.right - S(1), er.bottom }; fillR(dc, ul, C_ACC);
    }
    RECT tr = { pad, top + S(16), textR, H - S(14) };
    if (mode == M_ASKT) {
        tr.bottom -= S(22);
        long long left = (long long)(asktEnd - GetTickCount64()); if (left < 0) left = 0;
        wchar_t s[128]; wsprintfW(s, L"Осталось %d сек. Не ответишь — верну как было.", (int)((left + 999) / 1000));
        RECT sr = { pad, H - S(34), textR, H - S(12) }; drawText(dc, fSmall, C_WARN, s, sr, DT_SINGLELINE);
    }
    int th = textH(dc, fBold, prompt, tr.right - tr.left);
    if (th < tr.bottom - tr.top) { int off = (tr.bottom - tr.top - th) / 2; tr.top += off; }
    drawText(dc, fBold, C_TEXT, prompt, tr, DT_WORDBREAK | DT_EDITCONTROL | DT_END_ELLIPSIS);
    for (int i = 0; i < nbtn; i++) button(dc, btn[i].r, btn[i].label, btn[i].style == 1, hover == i);
}
static void gatherPc(void) {
    wchar_t v[256]; DWORD sz; const wchar_t *k = L"SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion";
    wchar_t prod[128] = L"Windows", disp[32] = L"", build[32] = L"";
    sz = sizeof prod; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"ProductName", RRF_RT_REG_SZ, NULL, prod, &sz);
    sz = sizeof disp; if (RegGetValueW(HKEY_LOCAL_MACHINE, k, L"DisplayVersion", RRF_RT_REG_SZ, NULL, disp, &sz) != ERROR_SUCCESS) { sz = sizeof disp; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"ReleaseId", RRF_RT_REG_SZ, NULL, disp, &sz); }
    sz = sizeof build; RegGetValueW(HKEY_LOCAL_MACHINE, k, L"CurrentBuild", RRF_RT_REG_SZ, NULL, build, &sz);
    if (_wtoi(build) >= 22000) { wchar_t *p = wcsstr(prod, L"Windows 10"); if (p) p[9] = L'1'; }
    wsprintfW(pcWin, L"%s%s%s", prod, *disp ? L", " : L"", disp);
    v[0] = 0; sz = sizeof v; RegGetValueW(HKEY_LOCAL_MACHINE, L"HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", L"ProcessorNameString", RRF_RT_REG_SZ, NULL, v, &sz);
    { wchar_t *o = pcCpu; int sp = 1; for (wchar_t *q = v; *q && o < pcCpu + 150; q++) { if (*q == L' ') { if (!sp) *o++ = L' '; sp = 1; } else { *o++ = *q; sp = 0; } } if (o > pcCpu && o[-1] == L' ') o--; *o = 0; }
    if (!*pcCpu) lstrcpyW(pcCpu, L"Процессор не определился");
    MEMORYSTATUSEX ms; ms.dwLength = sizeof ms;
    if (GlobalMemoryStatusEx(&ms)) { pcRamGb = (int)((ms.ullTotalPhys + (512ull << 20)) >> 30); pcRamPct = (int)ms.dwMemoryLoad; wsprintfW(pcRam, L"%d ГБ, занято %d%%", pcRamGb, pcRamPct); }
    wchar_t win[MAX_PATH], root[4]; GetWindowsDirectoryW(win, MAX_PATH); root[0] = win[0]; root[1] = L':'; root[2] = L'\\'; root[3] = 0; pcSysDrive = win[0];
    ULARGE_INTEGER fr, tot, tf;
    if (GetDiskFreeSpaceExW(root, &fr, &tot, &tf) && tot.QuadPart) {
        pcDiskFree = (int)(fr.QuadPart >> 30); pcDiskTot = (int)(tot.QuadPart >> 30);
        wsprintfW(pcDisk, L"свободно %d из %d ГБ", pcDiskFree, pcDiskTot);
        pcDiskPct = (int)(100 - fr.QuadPart * 100 / tot.QuadPart);
    }
}
static int engineBusy(void) { return engineAlive && !initRunning; }
static void drawLogo(HDC dc, int x, int y) {
    int d = S(34); RECT lg = { x, y, x + d, y + d }; gradRound(dc, lg, S(9), C_ACC, C_ACC2);
    RECT tl = lg; tl.top -= S(1); drawText(dc, fLogo, C_WHITE, L"T", tl, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    SIZE sz; SelectObject(dc, fLogo); GetTextExtentPoint32W(dc, L"TUNE", 4, &sz);
    int tx = lg.right + S(10);
    RECT w1 = { tx, y - S(3), tx + sz.cx + S(4), y + S(21) }; drawText(dc, fLogo, C_TEXT, L"TUNE", w1, DT_SINGLELINE | DT_VCENTER);
    RECT w2 = { tx + sz.cx, y - S(3), tx + sz.cx + S(40), y + S(21) }; drawText(dc, fLogo, C_ACC, L"vo", w2, DT_SINGLELINE | DT_VCENTER);
    RECT w3 = { tx, y + S(19), x + sideW - S(20), y + S(36) }; drawText(dc, fSmall, C_SOFT, L"ремонт и ускорение ПК", w3, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
}
static void drawSidebar(HDC dc) {
    RECT sb = { 0, 0, sideW, H }; fillR(dc, sb, C_BG);
    drawLogo(dc, S(20), S(24));
    int y = S(84), ih = S(36);
    for (int i = 0; i < NNAV; i++) {
        if (tempHome && !wcscmp(nav[i].action, L"stick")) { SetRectEmpty(&navR[i]); continue; }   // чужой ПК без флешки мастера — раздела нет
        if (i == NAV_UNDO) {   // отмена — отдельно, внизу
            int by = H - S(92); if (by < y + S(16)) by = y + S(16);
            hline(dc, S(20), sideW - S(20), by - S(10), C_LINE); y = by;
        } else if (nav[i].group) {
            y += S(10); RECT gr = { S(22), y, sideW - S(12), y + S(20) }; drawText(dc, fSmall, C_SOFT, nav[i].group, gr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS); y += S(24);
        }
        RECT r = { S(8), y, sideW - S(8), y + ih }; navR[i] = r; y += ih + S(2);
        int act = (i == 0 && (screen == 0 || activeNav == 0)) || (i > 0 && screen == 1 && i == activeNav);
        int dis = engineBusy() && !act;
        if (act) { fillRound(dc, r, S(4), C_NAVA); int my = (r.top + r.bottom) / 2; RECT ab = { r.left, my - S(8), r.left + S(3), my + S(8) }; fillRound(dc, ab, S(2), C_ACC); }
        else if (hoverNav == i && !dis) fillRound(dc, r, S(4), C_NAVH);
        RECT ir = { r.left + S(12), r.top, r.left + S(36), r.bottom };
        if (haveIcons) drawText(dc, fIcon, dis ? C_DIM : nav[i].col, nav[i].icon, ir, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
        else fillCircle(dc, ir.left + S(7), r.top + (ih - S(8)) / 2, S(8), dis ? C_DIM : nav[i].col);
        RECT tr = { r.left + S(46), r.top, r.right - S(24), r.bottom }; drawText(dc, act ? fBold : fBody, dis ? C_DIM : C_TEXT, nav[i].label, tr, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        if (nav[i].action && !wcscmp(nav[i].action, L"stick") && (stickState == 2 || tempHome)) fillCircle(dc, r.right - S(18), r.top + (ih - S(8)) / 2, S(8), C_WARN);
    }
    RECT vr = { S(24), H - S(34), sideW - S(12), H - S(12) }; drawText(dc, fSmall, C_DIM, L"Tunevo 19", vr, DT_SINGLELINE | DT_VCENTER);
}
static void addHot(RECT r, int n) { if (nhot < 24) { hot[nhot].r = r; hot[nhot].nav = n; nhot++; } }
static void miniBar(HDC dc, int x, int y, int w, const wchar_t *cap, const wchar_t *val, int pct) {
    RECT a = { x, y, x + w, y + S(18) }; drawText(dc, fSmall, C_SOFT, cap, a, DT_SINGLELINE | DT_VCENTER);
    drawText(dc, fBold, C_TEXT, val, a, DT_SINGLELINE | DT_VCENTER | DT_RIGHT | DT_END_ELLIPSIS);
    RECT tk = { x, y + S(24), x + w, y + S(28) }; bar(dc, tk, pct);
}
static void drawHome(HDC dc) {
    nhot = 0;
    int pad = S(28), x0 = sideW + pad, w = W - sideW - 2 * pad, y = headH + S(4) - scrollY;
    HRGN rg = CreateRectRgn(sideW, headH, W, H); SelectClipRgn(dc, rg);
    // ---- карточка этого ПК: сведения и одна главная кнопка ----
    int ch = S(170); RECT dv = { x0, y, x0 + w, y + ch }; int hov = hoverHot == 0;
    card(dc, dv, C_CARD, C_LINE);
    int d = S(64); RECT ic = { dv.left + S(22), dv.top + S(24), dv.left + S(22) + d, dv.top + S(24) + d };
    gradRound(dc, ic, S(12), C_ACC, C_ACC2); glyph(dc, fIconBig, C_WHITE, L"\xE7F8", L"PC", ic);
    int bw = S(180), bh = S(44), bx = dv.right - S(24) - bw;
    RECT bt = { bx, dv.top + S(44), bx + bw, dv.top + S(44) + bh };
    fillRound(dc, bt, S(4), hov ? C_ACCH : C_ACC); drawText(dc, fBig, C_WHITE, L"Проверить ПК", bt, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    RECT n1 = { bx - S(20), bt.bottom + S(10), bx + bw + S(20), bt.bottom + S(26) }; drawText(dc, fSmall, C_SOFT, L"около минуты", n1, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    RECT n2 = { bx - S(20), bt.bottom + S(26), bx + bw + S(20), bt.bottom + S(42) }; drawText(dc, fSmall, C_SOFT, L"без твоего «да» не меняю", n2, DT_SINGLELINE | DT_CENTER | DT_VCENTER);
    addHot(bt, -1);
    int tx = ic.right + S(18), tr = bx - S(24);
    RECT a = { tx, dv.top + S(28), tr, dv.top + S(56) }; drawText(dc, fCardT, C_TEXT, pcWin, a, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    wchar_t ln[260]; wsprintfW(ln, L"%s  \x00B7  %d ГБ памяти", pcCpu, pcRamGb);
    RECT b = { tx, dv.top + S(58), tr, dv.top + S(78) }; drawText(dc, fSmall, C_SOFT, ln, b, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    int mw = (tr - tx - S(20)) / 2;
    wchar_t v1[64], v2[64], c2[32];
    wsprintfW(v1, L"%d%% занято", pcRamPct); wsprintfW(v2, L"свободно %d из %d ГБ", pcDiskFree, pcDiskTot); wsprintfW(c2, L"Диск %c:", pcSysDrive ? pcSysDrive : L'C');
    if (mw > S(120)) { miniBar(dc, tx, dv.top + S(96), mw, L"Память", v1, pcRamPct); miniBar(dc, tx + mw + S(20), dv.top + S(96), mw, c2, v2, pcDiskPct); }
    RECT lc = { dv.left + S(22), dv.bottom - S(32), tr, dv.bottom - S(12) };
    drawText(dc, fSmall, C_SOFT, L"Нажми «Проверить ПК» — результаты появятся здесь же. Перед изменениями делаю точку восстановления.", lc, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    y = dv.bottom + S(30);
    // ---- что стоит сделать: только то, что видно на этом ПК ----
    RECT st = { x0, y, x0 + w, y + S(22) }; drawText(dc, fSect, C_TEXT, L"Что стоит сделать", st, DT_SINGLELINE | DT_VCENTER); y += S(32);
    struct { int lv; wchar_t t[160], s[200]; int to; } hint[5]; int nh = 0;
    if (pcDiskTot > 0 && pcDiskPct >= 85) { hint[nh].lv = pcDiskPct >= 93 ? 3 : 2; wsprintfW(hint[nh].t, L"Диск %c: почти заполнен (%d%%)", pcSysDrive ? pcSysDrive : L'C', pcDiskPct); lstrcpyW(hint[nh].s, L"Перенеси игры и большие папки на другой диск — Windows станет быстрее"); hint[nh].to = navOf(L"disks"); nh++; }
    if (pcRamGb > 0 && pcRamGb <= 4) { hint[nh].lv = 2; wsprintfW(hint[nh].t, L"Мало памяти: %d ГБ", pcRamGb); lstrcpyW(hint[nh].s, L"Для Windows 10/11 и игр лучше 8–16 ГБ. Посмотри, что можно докупить"); hint[nh].to = navOf(L"upgrade"); nh++; }
    else if (pcRamPct >= 85) { hint[nh].lv = 2; wsprintfW(hint[nh].t, L"Память занята на %d%%", pcRamPct); lstrcpyW(hint[nh].s, L"Проверка покажет, что её занимает, и предложит убрать лишнее"); hint[nh].to = -1; nh++; }
    if (!tempHome && stickState == 2) { hint[nh].lv = 2; lstrcpyW(hint[nh].t, L"На флешке не всё скачано"); lstrcpynW(hint[nh].s, *stickText ? stickText : L"Докачаю недостающее", 200); hint[nh].to = navOf(L"stick"); nh++; }
    if (!nh) { hint[0].lv = 0; lstrcpyW(hint[0].t, L"Пока всё спокойно"); lstrcpyW(hint[0].s, L"Остальное, что тормозит, найдёт проверка"); hint[0].to = -2; nh = 1; }
    int rh = S(64); RECT lst = { x0, y, x0 + w, y + rh * nh }; card(dc, lst, C_CARD, C_LINE);
    for (int i = 0; i < nh; i++) {
        RECT r = { x0, y + i * rh, x0 + w, y + (i + 1) * rh }; int click = hint[i].to != -2, hv = click && hoverHot == nhot;
        if (hv) { RECT hr = r; InflateRect(&hr, -S(1), -S(1)); fillRound(dc, hr, S(7), C_CARDH); }
        if (i) hline(dc, r.left + S(56), r.right - S(16), r.top, C_SEP);
        statusIcon(dc, r.left + S(20), r.top + (rh - S(20)) / 2, S(20), hint[i].lv);
        const wchar_t *lk = hint[i].to == -1 ? L"Проверить ПК" : hint[i].to >= 0 ? nav[hint[i].to].label : L"";
        int lw = 0; if (*lk) { SIZE sz; SelectObject(dc, fBold); GetTextExtentPoint32W(dc, lk, lstrlenW(lk), &sz); lw = sz.cx + S(30); }
        RECT t1 = { r.left + S(56), r.top + S(12), r.right - S(24) - lw, r.top + S(34) }; drawText(dc, fBody, C_TEXT, hint[i].t, t1, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        RECT t2 = { r.left + S(56), r.top + S(34), r.right - S(24) - lw, r.top + S(52) }; drawText(dc, fSmall, C_SOFT, hint[i].s, t2, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
        if (*lk) {
            RECT lr = { r.right - S(20) - lw, r.top, r.right - S(36), r.bottom }; drawText(dc, fBold, C_ACC, lk, lr, DT_SINGLELINE | DT_VCENTER | DT_RIGHT);
            RECT cv = { r.right - S(36), r.top, r.right - S(16), r.bottom }; glyph(dc, fIconSm, C_ACC, L"\xE76C", L">", cv);
            addHot(r, hint[i].to);
        }
    }
    y += rh * nh + S(14);
    RECT ft = { x0, y, x0 + w, y + S(18) }; drawText(dc, fSmall, C_SOFT, L"Тут только то, что видно на этом ПК. Инструменты — в меню слева.", ft, DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    y += S(30);
    contentH = y + scrollY - headH + S(10);
    SelectClipRgn(dc, NULL); DeleteObject(rg);
}
static int navAt(int x, int y) { POINT p = { x, y }; if (x >= sideW) return -1; for (int i = 0; i < NNAV; i++) if (PtInRect(&navR[i], p)) return i; return -1; }
static int hotAt(int x, int y) { POINT p = { x, y }; if (screen != 0 || y < headH) return -1; for (int i = 0; i < nhot; i++) if (PtInRect(&hot[i].r, p)) return i; return -1; }
static void relayout(int stick);
static void startAction(int i) {
    wchar_t a[64]; wsprintfW(a, L"-Action %s", nav[i].action);
    clearAll(); screen = 1; activeNav = i; progM = 0; scrollY = 0; lstrcpynW(subTitle, i ? nav[i].label : L"Проверка ПК", 512);
    if (!startEngine(L"Uskorit-Perenesti.ps1", a)) {
        handleProto(L"BAD\tНе нашёл файлы программы на флешке. Открой программу с интернетом — она докачает.");
        mode = M_DONE; nbtn = 0; lstrcpynW(prompt, L"Не запустилось.", 2048); addBtn(L"На главную", "", 1); layoutBar(); relayout(1); return;
    }
    setBusy(); relayout(1);
}
static void runCheck(void) {   // главная кнопка «Проверить ПК»
    if (engineBusy()) { MessageBeep(MB_ICONINFORMATION); return; }
    if (initRunning) { pendingNav = 0; clearAll(); screen = 1; activeNav = 0; lstrcpyW(subTitle, L"Проверка ПК"); setBusy(); relayout(1); return; }
    startAction(0);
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
    drawHeader(dc); drawBar(dc); drawSidebar(dc);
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
        makeFonts(); brEdit = CreateSolidBrush(C_WHITE); headH = S(92); barH = S(56); sideW = S(256); gatherPc();
        SetTimer(h, 1, 30, NULL);
        return 0; }
    case WM_CTLCOLOREDIT: SetTextColor((HDC)w, C_TEXT); SetBkColor((HDC)w, C_WHITE); return (LRESULT)brEdit;
    case WM_SIZE: W = LOWORD(l); H = HIWORD(l); sideW = W < S(980) ? S(224) : S(256); layoutBar(); relayout(0); return 0;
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
        else if (ht >= 0) { if (hot[ht].nav < 0) runCheck(); else goNav(hot[ht].nav); }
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
        if (initRunning) { initRunning = 0; if (pendingNav >= 0) { int p = pendingNav; pendingNav = -1; startAction(p); } else InvalidateRect(h, NULL, FALSE); return 0; }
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
            activeNav = navOf((int)w == 13 ? L"zamer" : L"ekran");
            int ok2 = (int)w == 11 ? startEngine(L"Ekran-Migaet.ps1", L"-After") : (int)w == 12 ? startEngine(L"Ekran-Migaet.ps1", L"") : startEngine(L"Uskorit-Perenesti.ps1", L"-Zamer");
            if (!ok2) {
                handleProto(L"BAD\tНе нашёл файлы программы на флешке. Открой Tunevo с интернетом — она докачает.");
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
            MessageBoxW(h, L"Сейчас программа работает. Закрыть окно можно, когда она спросит что-то или закончит — так ничего не сломается.", L"Tunevo", MB_ICONINFORMATION);
            return 0;
        }
        if (mode == M_ASKT) { closeAsked = 1; addAnswer(prompt, L"Окно закрывают — вернул как было"); sendReply("н"); setBusy(); relayout(1); return 0; }
        CloseHandle(hInW); hInW = NULL; DestroyWindow(h); return 0;
    case WM_DESTROY:
        if (tempHome && home[0] && wcsstr(home, L"fleshka-mastera-run")) {   // запуск без флешки: только своя временная папка: временную папку убираем за собой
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
// Флешка мастера = флешка с ключом MASTER\_owner.key. Чужие флешки программа не трогает:
// у человека, скачавшего Tunevo с сайта, ключа нет — программа работает во временной папке.
static int isOwner(const wchar_t *d) {
    wchar_t p[MAX_PATH]; char b[32] = ""; DWORD n = 0; wsprintfW(p, L"%s\\MASTER\\_owner.key", d);
    HANDLE f = CreateFileW(p, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, 0, NULL);
    if (f == INVALID_HANDLE_VALUE) return 0;
    ReadFile(f, b, 12, &n, NULL); CloseHandle(f); return n == 12 && !memcmp(b, "tunevo-owner", 12);
}
static int ownerStick(const wchar_t *d) {
    if (!hasKit(d)) return 0;
    if (isOwner(d)) return 1;
    // набор на флешке уже есть, а ключа нет — это твоя флешка со старой версии: выдаю ключ один раз.
    // Новая Tunevo сама кладёт набор только на флешку с ключом, так что чужая флешка сюда не попадёт.
    wchar_t p[MAX_PATH];
    wsprintfW(p, L"%s\\MASTER\\_owner.key", d);
    HANDLE f = CreateFileW(p, GENERIC_WRITE, 0, NULL, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, NULL);
    if (f != INVALID_HANDLE_VALUE) {
        static const char k[] = "tunevo-owner\r\nКлюч флешки мастера: с ним Tunevo докачивает и обновляет эту флешку. Не удаляй.\r\n";
        DWORD n; WriteFile(f, k, (DWORD)(sizeof k - 1), &n, NULL); CloseHandle(f);
    }
    return isOwner(d);
}
// Где флешка: сама программа на флешке мастера, или ищем флешку мастера, или (флешки нет) временная папка
static void findHome(const wchar_t *me, int copySelf) {
    wchar_t dir[MAX_PATH], win[MAX_PATH], root[8], p[MAX_PATH];
    lstrcpynW(dir, me, MAX_PATH); wchar_t *sl = wcsrchr(dir, L'\\'); if (sl) *sl = 0;
    GetWindowsDirectoryW(win, MAX_PATH);
    // старый Master.exe внутри MASTER
    sl = wcsrchr(dir, L'\\');
    if (sl && !lstrcmpiW(sl + 1, L"MASTER")) { wchar_t up[MAX_PATH]; lstrcpynW(up, dir, (int)(sl - dir) + 1); if (ownerStick(up)) { lstrcpynW(home, up, MAX_PATH); return; } }
    wsprintfW(root, L"%c:\\", dir[0]);
    if (dir[1] == L':' && towupper(dir[0]) != towupper(win[0])) {
        if (ownerStick(dir)) { lstrcpynW(home, dir, MAX_PATH); return; }
    }
    for (wchar_t c = L'D'; c <= L'Z'; c++) {
        if (towupper(c) == towupper(win[0])) continue;
        wchar_t r2[4] = { c, L':', 0, 0 }, rr[4] = { c, L':', L'\\', 0 };
        UINT dt = GetDriveTypeW(rr); if (dt != DRIVE_REMOVABLE && dt != DRIVE_FIXED) continue;
        if (!ownerStick(r2)) continue;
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
                // Только добавляю и обновляю файлы набора. Ничего не удаляю. Твои настройки (programs.txt, ventoy.json,
                // windows-*.xml) не перезаписываю, если они уже есть; свои папки (_Старое, _Данные_ПК, ISO, Soft) не трогаю.
                wsprintfW(cmd, L"robocopy.exe \"%s\" \"%s\\.\" /E /R:2 /W:1 /NP /NFL /NDL /NJH /NJS /XF Fleshka-Mastera.exe Tunevo.exe README.md ПРОВЕРИТЬ_ПК.cmd ЭКРАН_МИГАЕТ.cmd СОБРАТЬ_ФЛЕШКУ.cmd programs.txt ventoy.json windows-auto.xml windows-light.xml /XD src _Старое_можно_удалить _Данные_ПК _temp", src, home);
                DWORD rc = runHidden(cmd);
                // настройки — только если их на флешке ещё нет (/XC /XN /XO: существующие файлы не трогаются)
                wsprintfW(cmd, L"robocopy.exe \"%s\" \"%s\\.\" programs.txt ventoy.json windows-auto.xml windows-light.xml /S /XC /XN /XO /XD src /R:2 /W:1 /NP /NFL /NDL /NJH /NJS", src, home);
                runHidden(cmd);
                if (rc < 8 && hasKit(home)) ok = 1;
                wsprintfW(nw, L"%s\\Fleshka-Mastera.exe", src); wsprintfW(tgt, L"%s\\Fleshka-Mastera.exe", home);
                if (ok == 1 && tempHome) CopyFileW(fsz(nw) > 50000 ? nw : me, tgt, FALSE);   // чтобы «Собрать флешку» положил её и на флешку
                else if (ok == 1 && fsz(nw) > 50000) {
                    // на флешке программа может лежать под двумя именами: Fleshka-Mastera.exe и Tunevo.exe
                    static const wchar_t *names[2] = { L"Fleshka-Mastera", L"Tunevo" };
                    for (int q = 0; q < 2; q++) {
                        wsprintfW(tgt, L"%s\\%s.exe", home, names[q]);
                        int mine = !lstrcmpiW(tgt, me);
                        if (q == 1 && !mine && fsz(tgt) < 0) continue;   // Tunevo.exe обновляю, только если она там есть
                        if (sameFile(nw, tgt)) continue;
                        if (mine) {
                            wsprintfW(old, L"%s\\%s.old", home, names[q]); DeleteFileW(old);
                            if (MoveFileW(me, old)) { if (!CopyFileW(nw, tgt, FALSE)) MoveFileW(old, me); }
                        } else CopyFileW(nw, tgt, FALSE);
                    }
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
    { wchar_t o[MAX_PATH]; lstrcpynW(o, me, MAX_PATH); wchar_t *d = wcsrchr(o, L'\\'); if (d) { lstrcpyW(d, L"\\Fleshka-Mastera.old"); DeleteFileW(o); lstrcpyW(d, L"\\Tunevo.old"); DeleteFileW(o); } }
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
    wc.hCursor = LoadCursor(NULL, IDC_ARROW); wc.lpszClassName = L"TunevoMain";
    wc.hIcon = LoadIconW(inst, MAKEINTRESOURCEW(1)); wc.hIconSm = wc.hIcon;
    RegisterClassExW(&wc);
    HDC sdc = GetDC(NULL); dpi = GetDeviceCaps(sdc, LOGPIXELSY); ReleaseDC(NULL, sdc);
    int ww = S(1100), wh = S(760);
    RECT wa; SystemParametersInfoW(SPI_GETWORKAREA, 0, &wa, 0);
    if (ww > wa.right - wa.left) ww = wa.right - wa.left; if (wh > wa.bottom - wa.top) wh = wa.bottom - wa.top;
    hwnd = CreateWindowExW(0, wc.lpszClassName, L"Tunevo", WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
        wa.left + (wa.right - wa.left - ww) / 2, wa.top + (wa.bottom - wa.top - wh) / 2, ww, wh, NULL, NULL, inst, NULL);
    // светлая рамка окна в цвет программы на Windows 11 (на старых Windows — обычная рамка)
    HMODULE dw = LoadLibraryW(L"dwmapi.dll");
    if (dw) { typedef HRESULT (WINAPI *DS)(HWND, DWORD, LPCVOID, DWORD); DS f = (DS)GetProcAddress(dw, "DwmSetWindowAttribute"); if (f) { COLORREF cap = C_BG, txt = C_TEXT; f(hwnd, 35, &cap, sizeof cap); f(hwnd, 36, &txt, sizeof txt); } }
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
