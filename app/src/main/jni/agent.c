#include <jni.h>
#include <jvmti.h>
#include <android/log.h>
#include <stdarg.h>
#include <string.h>

#define TAG "ShellHookAgent"

static jvmtiEnv* g_jvmti = NULL;
static volatile int g_method_hits = 0;

static void logi(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(ANDROID_LOG_INFO, TAG, fmt, ap);
    va_end(ap);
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

/* JVMTI 方法进入事件回调 —— 证明我们真的 hook 进了 ART 的方法调用路径（采样 8 条后自动关掉） */
static void JNICALL cbMethodEntry(jvmtiEnv* jvmti, JNIEnv* env, jthread thread, jmethodID method) {
    if (g_method_hits >= 8) return;
    g_method_hits++;
    char* name = NULL;
    char* sig = NULL;
    char* clsig = NULL;
    jclass cls = NULL;
    if ((*jvmti)->GetMethodName(jvmti, method, &name, &sig, NULL) == JVMTI_ERROR_NONE) {
        if ((*jvmti)->GetMethodDeclaringClass(jvmti, method, &cls) == JVMTI_ERROR_NONE && cls != NULL) {
            (*jvmti)->GetClassSignature(jvmti, cls, &clsig, NULL);
        }
        logi("METHOD_ENTRY %s%s.%s", clsig ? clsig : "?", name ? name : "?", sig ? sig : "");
        if (name) (*jvmti)->Deallocate(jvmti, (unsigned char*)name);
        if (sig) (*jvmti)->Deallocate(jvmti, (unsigned char*)sig);
        if (clsig) (*jvmti)->Deallocate(jvmti, (unsigned char*)clsig);
    }
    if (g_method_hits >= 8) {
        (*jvmti)->SetEventNotificationMode(jvmti, JVMTI_DISABLE, JVMTI_EVENT_METHOD_ENTRY, NULL);
        logi("method-entry sampling stopped (8 hits)");
    }
}

/*
 * 由 `am attach-agent <pkg> /data/local/tmp/shellhook_agent.so` 加载到目标进程。
 * 做了三件事：Log 标记 / Toast 提示 / JVMTI MethodEntry 事件 hook（采样）。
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
        logi("options=%s", options);
    }
    tryToast(env, "ShellHook: JVMTI agent attached");

    if ((*vm)->GetEnv(vm, (void**)&g_jvmti, JVMTI_VERSION_1_2) == JNI_OK && g_jvmti != NULL) {
        jvmtiCapabilities caps;
        memset(&caps, 0, sizeof(caps));
        caps.can_generate_method_entry_events = 1;
        jvmtiError e = (*g_jvmti)->AddCapabilities(g_jvmti, &caps);
        if (e == JVMTI_ERROR_NONE) {
            jvmtiEventCallbacks cb;
            memset(&cb, 0, sizeof(cb));
            cb.MethodEntry = &cbMethodEntry;
            (*g_jvmti)->SetEventCallbacks(g_jvmti, &cb, (jint)sizeof(cb));
            (*g_jvmti)->SetEventNotificationMode(g_jvmti, JVMTI_ENABLE, JVMTI_EVENT_METHOD_ENTRY, NULL);
            logi("JVMTI method-entry hook ENABLED (sampled, 8 hits)");
        } else {
            logi("AddCapabilities failed: %d", (int)e);
        }
    } else {
        logi("jvmtiEnv unavailable");
    }
    return JNI_OK;
}
