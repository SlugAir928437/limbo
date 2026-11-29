#ifndef LIMBO_COMPAT_QEMU_H
#define LIMBO_COMPAT_QEMU_H

/* 会被 QEMU 的 -include 带进 .S 汇编；汇编预处理器不能解析 C 头。 */
#if !defined(__ASSEMBLER__)

#include <jni.h>

typedef struct sdl_res_t {
	int width;
	int height;
} sdl_res_t;

void Android_JNI_SetVMResolution(int width, int height);

#endif /* !__ASSEMBLER__ */

#endif
