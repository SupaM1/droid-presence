// Minimal JNI surface over the Discord Social SDK's Rich Presence (RPC, no-auth) API.
// Kept deliberately small: all app logic (what to show, when, overrides, Deezer lookups)
// lives in Kotlin. This file only translates calls through to discordpp::Client.
#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

#include <android/log.h>
#include <jni.h>

#include <memory>
#include <optional>
#include <string>

#define LOG_TAG "DiscordBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::shared_ptr<discordpp::Client> gClient;

std::optional<std::string> ToOptionalString(JNIEnv* env, jstring value) {
    if (value == nullptr) return std::nullopt;
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

discordpp::Client& GetOrCreateClient() {
    if (!gClient) {
        gClient = std::make_shared<discordpp::Client>();
    }
    return *gClient;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_amc_discordpresence_discord_DiscordBridge_nativeHello(JNIEnv* env, jobject /* thiz */) {
    return env->NewStringUTF("discordbridge native library loaded OK");
}

extern "C" JNIEXPORT void JNICALL
Java_com_amc_discordpresence_discord_DiscordBridge_nativeSetApplicationId(
        JNIEnv* /* env */, jobject /* thiz */, jlong applicationId) {
    GetOrCreateClient().SetApplicationId(static_cast<uint64_t>(applicationId));
    LOGI("SetApplicationId(%lld)", static_cast<long long>(applicationId));
}

extern "C" JNIEXPORT void JNICALL
Java_com_amc_discordpresence_discord_DiscordBridge_nativeUpdatePresence(
        JNIEnv* env, jobject /* thiz */, jint activityType, jstring name, jstring state,
        jstring details, jstring largeImageUrl, jstring largeImageText, jlong startTimestampSec,
        jlong endTimestampSec) {
    discordpp::Activity activity;
    activity.SetType(static_cast<discordpp::ActivityTypes>(activityType));

    if (auto value = ToOptionalString(env, name)) {
        activity.SetName(*value);
    }
    activity.SetState(ToOptionalString(env, state));
    activity.SetDetails(ToOptionalString(env, details));

    auto imageUrl = ToOptionalString(env, largeImageUrl);
    if (imageUrl) {
        discordpp::ActivityAssets assets;
        assets.SetLargeImage(imageUrl);
        assets.SetLargeText(ToOptionalString(env, largeImageText));
        activity.SetAssets(std::move(assets));
    }

    if (startTimestampSec > 0) {
        discordpp::ActivityTimestamps timestamps;
        timestamps.SetStart(static_cast<uint64_t>(startTimestampSec));
        if (endTimestampSec > 0) {
            timestamps.SetEnd(static_cast<uint64_t>(endTimestampSec));
        }
        activity.SetTimestamps(std::move(timestamps));
    }

    GetOrCreateClient().UpdateRichPresence(std::move(activity), [](discordpp::ClientResult result) {
        if (result.Successful()) {
            LOGI("UpdateRichPresence succeeded");
        } else {
            LOGE("UpdateRichPresence failed");
        }
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_amc_discordpresence_discord_DiscordBridge_nativeClearPresence(
        JNIEnv* /* env */, jobject /* thiz */) {
    if (!gClient) return;
    discordpp::Activity empty;
    gClient->UpdateRichPresence(std::move(empty), [](discordpp::ClientResult result) {
        if (!result.Successful()) {
            LOGE("ClearPresence (empty UpdateRichPresence) failed");
        }
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_amc_discordpresence_discord_DiscordBridge_nativeRunCallbacks(
        JNIEnv* /* env */, jobject /* thiz */) {
    discordpp::RunCallbacks();
}
