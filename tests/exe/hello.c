/* A small Windows program for tests/exe.py: a window with a text field and a button that turns the window green and plays a tone. */
#include <windows.h>
#include <math.h>
static HWND edit, button; static HBRUSH back; static short tone[44100]; static HWAVEOUT out; static WAVEHDR head;
static LRESULT CALLBACK proc(HWND w, UINT m, WPARAM a, LPARAM b) {
    if (m == WM_COMMAND && (HWND)b == button) {
        char t[200] = ""; GetWindowTextA(edit, t, 200); HANDLE f = CreateFileA("said.txt", GENERIC_WRITE, 0, 0, CREATE_ALWAYS, 0, 0); DWORD n; WriteFile(f, t, lstrlenA(t), &n, 0); CloseHandle(f);
        back = CreateSolidBrush(RGB(0, 200, 0)); InvalidateRect(w, 0, TRUE);
        WAVEFORMATEX x = { WAVE_FORMAT_PCM, 1, 44100, 88200, 2, 16, 0 }; for (int i = 0; i < 44100; i++) tone[i] = (short)(12000 * sin(i * 0.0627));
        if (!waveOutOpen(&out, WAVE_MAPPER, &x, 0, 0, 0)) { head.lpData = (char *)tone; head.dwBufferLength = sizeof tone; waveOutPrepareHeader(out, &head, sizeof head); waveOutWrite(out, &head, sizeof head); }
        return 0;
    }
    if (m == WM_ERASEBKGND) { RECT r; GetClientRect(w, &r); FillRect((HDC)a, &r, back); return 1; }
    if (m == WM_DESTROY) { PostQuitMessage(0); return 0; }
    return DefWindowProcA(w, m, a, b);
}
int WINAPI WinMain(HINSTANCE h, HINSTANCE p, LPSTR c, int s) {
    back = CreateSolidBrush(RGB(200, 0, 0)); WNDCLASSA k = { 0 }; k.lpfnWndProc = proc; k.hInstance = h; k.lpszClassName = "hello"; k.hCursor = LoadCursor(0, IDC_ARROW); RegisterClassA(&k);
    HWND w = CreateWindowA("hello", "Hello from Windows", WS_OVERLAPPEDWINDOW | WS_VISIBLE, 100, 100, 600, 400, 0, 0, h, 0);
    edit = CreateWindowA("EDIT", "", WS_CHILD | WS_VISIBLE | WS_BORDER, 20, 20, 400, 30, w, 0, h, 0); button = CreateWindowA("BUTTON", "Press me", WS_CHILD | WS_VISIBLE, 20, 80, 200, 60, w, 0, h, 0);
    SetFocus(edit); MSG m; while (GetMessageA(&m, 0, 0, 0) > 0) { TranslateMessage(&m); DispatchMessageA(&m); } return 0;
}
