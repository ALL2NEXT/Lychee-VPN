#include "security.h"

#include "detection_utils.h"

#ifndef SECURITY_BLOCK_SCREENSHOTS
#define SECURITY_BLOCK_SCREENSHOTS 1
#endif

namespace vpn {
namespace security {

void applyScreenshotProtection(
        JNIEnv* env, jobject activity, std::vector<std::string>* findings) {
#if SECURITY_BLOCK_SCREENSHOTS
    if (env == nullptr || activity == nullptr) {
        addFinding(findings, "screenshot_protection_unavailable");
        return;
    }
    jclass actions = env->FindClass(
            "io/github/all2next/vpn/core/platform/security/NativeSecurityActions");
    jmethodID block = actions == nullptr ? nullptr : env->GetStaticMethodID(
            actions, "blockScreenshots", "(Landroid/app/Activity;)V");
    if (block == nullptr) {
        detection_utils::clearPendingException(env);
        if (actions != nullptr) env->DeleteLocalRef(actions);
        addFinding(findings, "screenshot_protection_unavailable");
        return;
    }
    env->CallStaticVoidMethod(actions, block, activity);
    const bool failed = env->ExceptionCheck();
    detection_utils::clearPendingException(env);
    env->DeleteLocalRef(actions);
    if (failed) addFinding(findings, "screenshot_protection_unavailable");
#else
    (void) env;
    (void) activity;
    (void) findings;
#endif
}

}  // security 命名空间结束
}  // vpn 命名空间结束
