#include <jni.h>
#include <cstring>
#include "usb_speed.h"

// Only the caller's Android UsbDeviceConnection owns fd. Do not dup or close it.
#define JNI_FN(name) Java_com_sonora_core_audio_NativeEngine_##name
namespace {
constexpr char audioDriver[] = "snd-usb-audio";

// Never unbind a different driver or another usbfs owner.
int driver(int fd, int number) {
    usbdevfs_getdriver query{};
    query.interface = number;
    if (ioctl(fd, USBDEVFS_GETDRIVER, &query) < 0) return errno == ENODATA ? 0 : -errno;
    return std::strncmp(query.driver, audioDriver, sizeof(query.driver)) == 0 ? 1 : -EBUSY;
}
}

extern "C" JNIEXPORT jintArray JNICALL JNI_FN(usbProbeSpeed)(JNIEnv* env, jobject, jint fd) {
    const auto speed = usbfs::readSpeed(fd);
    const jint values[] = {speed.resolved(), speed.getSpeed, speed.extended, speed.slow};
    auto result = env->NewIntArray(4);
    if (result) env->SetIntArrayRegion(result, 0, 4, values);
    return result;
}

extern "C" JNIEXPORT jint JNICALL JNI_FN(usbAudioDriver)(JNIEnv*, jobject, jint fd, jint number) {
    return driver(fd, number);
}

extern "C" JNIEXPORT jint JNICALL JNI_FN(usbClaimAudio)(JNIEnv*, jobject, jint fd, jint number, jboolean detachAudio) {
    if (!detachAudio) {
        unsigned int index = number;
        return ioctl(fd, USBDEVFS_CLAIMINTERFACE, &index) < 0 ? -errno : 0;
    }
    // Atomic name check and claim. Never fall back to a blind forced detach.
    usbdevfs_disconnect_claim claim{};
    claim.interface = number;
    claim.flags = USBDEVFS_DISCONNECT_CLAIM_IF_DRIVER;
    std::memcpy(claim.driver, audioDriver, sizeof(audioDriver));
    return ioctl(fd, USBDEVFS_DISCONNECT_CLAIM, &claim) < 0 ? -errno : 0;
}

extern "C" JNIEXPORT jint JNICALL JNI_FN(usbReleaseAudio)(JNIEnv*, jobject, jint fd, jint number) {
    unsigned int index = number;
    return ioctl(fd, USBDEVFS_RELEASEINTERFACE, &index) < 0 ? -errno : 0;
}

extern "C" JNIEXPORT jintArray JNICALL JNI_FN(usbRestoreAudio)(JNIEnv* env, jobject, jint fd, jint number) {
    // Rebinding AC can restore AS. Never replace another owner. Preserve the
    // CONNECT result independently from the binding verified by GETDRIVER.
    const int before = driver(fd, number);
    int connect = 0, after = before;
    if (before == 0) {
        usbdevfs_ioctl request{};
        request.ifno = number;
        request.ioctl_code = USBDEVFS_CONNECT;
        if (ioctl(fd, USBDEVFS_IOCTL, &request) < 0) connect = -errno;
        after = driver(fd, number);
    }
    const jint values[] = {before, connect, after};
    auto result = env->NewIntArray(3);
    if (result) env->SetIntArrayRegion(result, 0, 3, values);
    return result;
}
