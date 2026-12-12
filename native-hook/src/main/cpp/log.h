#pragma once
#include <android/log.h>
#define VLOGI(...) __android_log_print(ANDROID_LOG_INFO, "VSpace", __VA_ARGS__)
#define VLOGW(...) __android_log_print(ANDROID_LOG_WARN, "VSpace", __VA_ARGS__)
#define VLOGE(...) __android_log_print(ANDROID_LOG_ERROR, "VSpace", __VA_ARGS__)
