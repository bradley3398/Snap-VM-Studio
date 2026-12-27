/*
 * Copyright (C) 2013 The Android Open Source Project
 * All rights reserved.
 * BSD-2-Clause License (AOSP Bionic).
 */
#pragma once

#include <asm/unistd.h>

#define MAX_ERRNO 4095

#define __bionic_asm_custom_entry(f)
#define __bionic_asm_custom_end(f)
#define __bionic_asm_function_type @function
#define __bionic_asm_custom_note_gnu_section()

#if defined(__aarch64__)
#include <private/bionic_asm_arm64.h>
#endif

#define ENTRY_NO_DWARF(f) \
    .text; \
    .globl f; \
    .balign __bionic_asm_align; \
    .type f, __bionic_asm_function_type; \
    f: \
    __bionic_asm_custom_entry(f); \

#define ENTRY(f) \
    ENTRY_NO_DWARF(f) \
    .cfi_startproc \

#define END_NO_DWARF(f) \
    .size f, .-f; \
    __bionic_asm_custom_end(f) \

#define END(f) \
    .cfi_endproc; \
    END_NO_DWARF(f) \

#define ENTRY_PRIVATE(f) \
    ENTRY(f); \
    .hidden f \

#define ENTRY_PRIVATE_NO_DWARF(f) \
    ENTRY_NO_DWARF(f); \
    .hidden f \

#define ALIAS_SYMBOL(alias, original) \
    .globl alias; \
    .equ alias, original

#define NOTE_GNU_PROPERTY() \
    __bionic_asm_custom_note_gnu_section()
