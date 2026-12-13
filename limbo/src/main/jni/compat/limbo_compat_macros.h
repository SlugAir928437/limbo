#ifndef LIMBO_COMPAT_MACROS_H
#define LIMBO_COMPAT_MACROS_H

/* 会被 QEMU 的 -include 带进 .S 汇编；不向汇编暴露 C 侧宏。 */
#if !defined(__ASSEMBLER__)

#define IOV_MAX 1024

#endif /* !__ASSEMBLER__ */

#endif
