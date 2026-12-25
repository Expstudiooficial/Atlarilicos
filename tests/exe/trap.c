/* Temporary: does a register that a call has to keep survive? */
#include <windows.h>
#include <math.h>
#include <stdio.h>
#define KEEP(name, f, args) { unsigned long long bad = 0, last = 0; for (int i = 0; i < 20000 && !bad; i++) { unsigned long long v; asm volatile("mov $0x123456789, %%rsi\n sub $0x40, %%rsp\n call *%1\n add $0x40, %%rsp\n mov %%rsi, %0" : "=b"(v) : "r"((void *)f), args : "rax", "rdx", "r8", "r9", "r10", "r11", "rsi", "rcx", "cc", "memory", "xmm0", "xmm1", "xmm2", "xmm3", "xmm4", "xmm5"); if (v != 0x123456789) { bad = i + 1; last = v; } } printf("%s: %s %llu %llx\n", name, bad ? "LOST" : "kept", bad, last); fflush(stdout); }
static void nothing(void) {}
int main(void) {
    HWND w = CreateWindowA("STATIC", "x", WS_VISIBLE | WS_OVERLAPPEDWINDOW, 0, 0, 100, 100, 0, 0, 0, 0); volatile double d = 1.5;
    KEEP("nothing", nothing, "r"((void*)0)) KEEP("GetTickCount", GetTickCount, "r"((void*)0)) KEEP("GetFocus", GetFocus, "r"((void*)0))
    double r = 0; for (int i = 0; i < 44100; i++) r += sin(i * .0627 * d); printf("sums %f\n", r); fflush(stdout);
    { unsigned long long v = 0, bad = 0; for (int i = 0; i < 44100 && !bad; i++) { asm volatile("mov $0x123456789, %%rsi\n fldl %1\n fsin\n fstp %%st(0)\n mov %%rsi, %0" : "=b"(v) : "m"(d) : "rsi", "st"); d = i * .0627; if (v != 0x123456789) bad = i + 1; } printf("fsin: %s %llu %llx\n", bad ? "LOST" : "kept", bad, v); }
    { unsigned long long v = 0, bad = 0; for (int i = 0; i < 300 && !bad; i++) { asm volatile("mov $0x123456789, %%rsi\n sub $0x40, %%rsp\n mov %1, %%rcx\n xor %%edx, %%edx\n mov $1, %%r8d\n call *%2\n add $0x40, %%rsp\n mov %%rsi, %0" : "=b"(v) : "r"(w), "r"((void *)InvalidateRect) : "rax", "rdx", "r8", "r9", "r10", "r11", "rsi", "rcx", "cc", "memory", "xmm0", "xmm1", "xmm2", "xmm3", "xmm4", "xmm5"); UpdateWindow(w); if (v != 0x123456789) bad = i + 1; } printf("InvalidateRect: %s %llu %llx\n", bad ? "LOST" : "kept", bad, v); }
    printf("end\n"); return 0;
}
