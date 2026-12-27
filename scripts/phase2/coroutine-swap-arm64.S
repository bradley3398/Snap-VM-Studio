/*
 * SnapVM Studio — Raw AArch64 BTI-safe coroutine context switcher for QEMU 11.2.0 on Android.
 *
 * Eliminates libc sigaltstack / SIGUSR2 / sigsetjmp / siglongjmp from qemu_coroutine_switch,
 * permanently preventing ARMv8.3-A FEAT_FPAC autiasp SIGILL (signal=4, si_code=2) faults
 * on Android 15-17 Snapdragon devices while retaining ARM64 BTI landing pads.
 *
 * Stack frame layout (160 bytes, 16-byte aligned):
 *   [sp +   0] x19, x20
 *   [sp +  16] x21, x22
 *   [sp +  32] x23, x24
 *   [sp +  48] x25, x26
 *   [sp +  64] x27, x28
 *   [sp +  80] x29 (fp), x30 (lr)
 *   [sp +  96] d8,  d9
 *   [sp + 112] d10, d11
 *   [sp + 128] d12, d13
 *   [sp + 144] d14, d15
 */

    .text
    .align 4
    .global snapvm_coro_swap
    .type snapvm_coro_swap, %function
snapvm_coro_swap:
    bti     c
    sub     sp, sp, #160
    stp     x19, x20, [sp, #0]
    stp     x21, x22, [sp, #16]
    stp     x23, x24, [sp, #32]
    stp     x25, x26, [sp, #48]
    stp     x27, x28, [sp, #64]
    stp     x29, x30, [sp, #80]
    stp     d8,  d9,  [sp, #96]
    stp     d10, d11, [sp, #112]
    stp     d12, d13, [sp, #128]
    stp     d14, d15, [sp, #144]

    mov     x2, sp
    str     x2, [x0]
    mov     sp, x1

    ldp     x19, x20, [sp, #0]
    ldp     x21, x22, [sp, #16]
    ldp     x23, x24, [sp, #32]
    ldp     x25, x26, [sp, #48]
    ldp     x27, x28, [sp, #64]
    ldp     x29, x30, [sp, #80]
    ldp     d8,  d9,  [sp, #96]
    ldp     d10, d11, [sp, #112]
    ldp     d12, d13, [sp, #128]
    ldp     d14, d15, [sp, #144]
    add     sp, sp, #160
    ret
    .size snapvm_coro_swap, . - snapvm_coro_swap

    .align 4
    .global snapvm_coro_bootstrap_init
    .type snapvm_coro_bootstrap_init, %function
snapvm_coro_bootstrap_init:
    bti     c
    /* x0 = aligned stack_top, x1 = entry(void *), x2 = arg */
    sub     x3, x0, #160
    str     x1, [x3, #0]       /* x19 slot = entry */
    str     x2, [x3, #8]       /* x20 slot = arg */
    str     xzr, [x3, #80]     /* x29/fp = 0 */
    adrp    x4, snapvm_coro_entry_trampoline
    add     x4, x4, :lo12:snapvm_coro_entry_trampoline
    str     x4, [x3, #88]      /* x30/lr = trampoline */
    mov     x0, x3
    ret
    .size snapvm_coro_bootstrap_init, . - snapvm_coro_bootstrap_init

    .align 4
    .type snapvm_coro_entry_trampoline, %function
snapvm_coro_entry_trampoline:
    bti     c
    mov     x0, x20
    blr     x19
    /* Coroutine entry must never return */
    brk     #1
    .size snapvm_coro_entry_trampoline, . - snapvm_coro_entry_trampoline

    /* Mark object file as BTI-compatible (GNU_PROPERTY_AARCH64_FEATURE_1_BTI = 1) */
    .section .note.gnu.property, "a"
    .p2align 3
    .long 4                     /* n_namesz = sizeof("GNU") */
    .long 16                    /* n_descsz */
    .long 5                     /* NT_GNU_PROPERTY_TYPE_0 */
    .asciz "GNU"
    .p2align 3
    .long 0xc0000000            /* GNU_PROPERTY_AARCH64_FEATURE_1_AND */
    .long 4                     /* pr_datasz */
    .long 1                     /* GNU_PROPERTY_AARCH64_FEATURE_1_BTI */
    .long 0                     /* padding */
