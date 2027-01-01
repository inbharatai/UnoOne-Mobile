#include <jni.h>
#include <algorithm>
#include <memory>
#include <stdexcept>
#include <string>
#include "tinyasr.h"

namespace {
using Models = std::unique_ptr<tinyasr_models, decltype(&tinyasr_free)>;
using Stream = std::unique_ptr<tinyasr_file, decltype(&tinyasr_file_free)>;

std::string utf8(JNIEnv *env, jstring input) {
    const char *value = env->GetStringUTFChars(input, nullptr);
    if (!value) throw std::runtime_error("Cannot read TinyASR argument");
    std::string text(value);
    env->ReleaseStringUTFChars(input, value);
    return text;
}

void fail(JNIEnv *env, const std::exception &error) {
    if (!env->ExceptionCheck()) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
    }
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_unoone_agent_voice_stt_TinyAsrNative_open(JNIEnv *env, jobject, jstring model, jstring vad) {
    try {
        if (tinyasr_version() != 10) throw std::runtime_error("Unexpected TinyASR API");
        char error[512]{};
        Models models(tinyasr_load_file(utf8(env, model).c_str(), utf8(env, vad).c_str(),
                                       error, sizeof(error)), tinyasr_free);
        if (!models) throw std::runtime_error(error);
        tinyasr_set_threads(models.get(), 4);
        return reinterpret_cast<jlong>(models.release());
    } catch (const std::exception &error) {
        fail(env, error);
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_unoone_agent_voice_stt_TinyAsrNative_decode(
        JNIEnv *env, jobject, jlong handle, jstring language, jfloatArray samples) {
    try {
        char error[512]{};
        Stream stream(tinyasr_file_new(reinterpret_cast<tinyasr_models *>(handle),
                                      utf8(env, language).c_str(), 4, error, sizeof(error)), tinyasr_file_free);
        if (!stream) throw std::runtime_error(error);
        std::string json = "[";
        auto drain = [&] {
            while (const char *piece = tinyasr_file_next(stream.get())) {
                if (json.size() > 1) json += ',';
                json += piece;
            }
        };
        // Feed one second at a time and drain between chunks, including the final short segment.
        float pcm[16000];
        const jsize length = env->GetArrayLength(samples);
        for (jsize start = 0; start < length; start += 16000) {
            const jsize count = std::min<jsize>(16000, length - start);
            env->GetFloatArrayRegion(samples, start, count, pcm);
            if (env->ExceptionCheck()) return nullptr;
            tinyasr_file_push(stream.get(), pcm, count);
            drain();
        }
        tinyasr_file_finish(stream.get());
        drain();
        json += ']';
        // JNI modified UTF-8 would corrupt supplementary Unicode characters in the transcript.
        auto bytes = env->NewByteArray(json.size());
        if (bytes) env->SetByteArrayRegion(bytes, 0, json.size(), reinterpret_cast<const jbyte *>(json.data()));
        return bytes;
    } catch (const std::exception &error) {
        fail(env, error);
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_unoone_agent_voice_stt_TinyAsrNative_close(JNIEnv *, jobject, jlong handle) {
    tinyasr_free(reinterpret_cast<tinyasr_models *>(handle));
}
