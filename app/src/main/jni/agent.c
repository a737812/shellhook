#include <jni.h>
#include <android/log.h>
#include <string.h>

#define TAG "ShellHookAgent"

static void logi(const char* msg) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "%s", msg);
}

static void jniLog(JNIEnv* env, const char* msg) {
    jclass logCls = (*env)->FindClass(env, "android/util/Log");
    if (logCls == NULL) return;
    jmethodID m = (*env)->GetStaticMethodID(env, logCls, "i", "(Ljava/lang/String;Ljava/lang/String;)I");
    if (m == NULL) return;
    jstring t = (*env)->NewStringUTF(env, "ShellHook");
    jstring s = (*env)->NewStringUTF(env, msg);
    (*env)->CallStaticIntMethod(env, logCls, m, t, s);
    (*env)->DeleteLocalRef(env, t);
    (*env)->DeleteLocalRef(env, s);
}

/* 尝试在目标进程弹 Toast（attach 线程不是主线程，失败只是无害跳过） */
static void tryToast(JNIEnv* env, const char* msg) {
    jclass atCls = (*env)->FindClass(env, "android/app/ActivityThread");
    if (atCls == NULL) return;
    jmethodID curApp = (*env)->GetStaticMethodID(env, atCls, "currentApplication", "()Landroid/app/Application;");
    if (curApp == NULL) return;
    jobject app = (*env)->CallStaticObjectMethod(env, atCls, curApp);
    if (app == NULL || (*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }

    jclass toastCls = (*env)->FindClass(env, "android/widget/Toast");
    if (toastCls == NULL) return;
    jmethodID makeText = (*env)->GetStaticMethodID(env, toastCls, "makeText",
            "(Landroid/content/Context;Ljava/lang/CharSequence;I)Landroid/widget/Toast;");
    if (makeText == NULL) return;
    jstring s = (*env)->NewStringUTF(env, msg);
    jobject toast = (*env)->CallStaticObjectMethod(env, toastCls, makeText, app, s, 1 /* LENGTH_LONG */);
    if (toast == NULL || (*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return; }
    jmethodID show = (*env)->GetMethodID(env, toastCls, "show", "()V");
    if (show != NULL) {
        (*env)->CallVoidMethod(env, toast, show);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    }
}

/*
 * 由 `am attach-agent <pkg> /data/local/tmp/shellhook_agent.so` 加载到目标进程。
 * JVMTI 的 Agent_OnAttach 入口 —— 只要它跑起来，就证明「不改 APK 的进程内注入」成立。
 */
JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    JNIEnv* env = NULL;
    if ((*vm)->GetEnv(vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) {
        logi("GetEnv failed");
        return JNI_ERR;
    }
    logi("Agent_OnAttach: attached into target process!");
    jniLog(env, "JVMTI agent attached: shell-only hook demo");
    if (options != NULL && options[0] != '\0') {
        __android_log_print(ANDROID_LOG_INFO, TAG, "options=%s", options);
    }
    tryToast(env, "ShellHook: JVMTI agent attached");
    return JNI_OK;
}
