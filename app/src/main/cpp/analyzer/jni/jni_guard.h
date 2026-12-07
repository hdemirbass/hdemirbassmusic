/*
 * Copyright (C) 2026 hdemirbassmusic contributors
 *
 * Companion JNI exception/bounds guard for the Orchard-derived analyzer JNI
 * bridge (licensed under GNU AGPLv3 or later, combined under AGPLv3 section 13).
 */

#ifndef HDEMIRBASSMUSIC_ANALYZER_JNI_GUARD_H_
#define HDEMIRBASSMUSIC_ANALYZER_JNI_GUARD_H_

#include <jni.h>

#include <cstddef>
#include <exception>
#include <limits>
#include <new>
#include <stdexcept>
#include <vector>

namespace hdemirbassmusic::smart::jni {

inline void ThrowJavaException(JNIEnv* env, const char* class_name, const char* message) {
  if (env == nullptr || env->ExceptionCheck()) return;
  jclass cls = env->FindClass(class_name);
  if (cls != nullptr) {
    env->ThrowNew(cls, message != nullptr ? message : "Native analyzer failure");
    env->DeleteLocalRef(cls);
  }
}

inline bool ReadFloatArray(JNIEnv* env, jfloatArray array, const char* name, std::vector<float>& out) {
  if (array == nullptr) {
    ThrowJavaException(env, "java/lang/IllegalArgumentException", name);
    return false;
  }
  const jsize count = env->GetArrayLength(array);
  if (count < 0) {
    ThrowJavaException(env, "java/lang/IllegalArgumentException", "Negative sample array length");
    return false;
  }
  out.resize(static_cast<size_t>(count));
  if (count > 0) {
    env->GetFloatArrayRegion(array, 0, count, out.data());
    if (env->ExceptionCheck()) return false;
  }
  return true;
}

inline jfloatArray ToJavaFloatArray(JNIEnv* env, const std::vector<float>& values) {
  if (values.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) {
    ThrowJavaException(env, "java/lang/OutOfMemoryError", "Analyzer output exceeds Java array size limit");
    return nullptr;
  }
  const jsize produced = static_cast<jsize>(values.size());
  jfloatArray result = env->NewFloatArray(produced);
  if (result == nullptr) {
    return nullptr;  // OOM; exception is already pending in JNIEnv.
  }
  if (produced > 0) {
    env->SetFloatArrayRegion(result, 0, produced, values.data());
    if (env->ExceptionCheck()) {
      env->DeleteLocalRef(result);
      return nullptr;
    }
  }
  return result;
}

template <typename Fn>
auto RunGuarded(JNIEnv* env, Fn&& fn) -> decltype(fn()) {
  using ReturnType = decltype(fn());
  try {
    return fn();
  } catch (const std::bad_alloc& e) {
    ThrowJavaException(env, "java/lang/OutOfMemoryError", e.what());
  } catch (const std::invalid_argument& e) {
    ThrowJavaException(env, "java/lang/IllegalArgumentException", e.what());
  } catch (const std::length_error& e) {
    ThrowJavaException(env, "java/lang/OutOfMemoryError", e.what());
  } catch (const std::exception& e) {
    ThrowJavaException(env, "java/lang/RuntimeException", e.what());
  } catch (...) {
    ThrowJavaException(env, "java/lang/RuntimeException", "Unknown native analyzer exception");
  }
  return ReturnType{};
}

}  // namespace hdemirbassmusic::smart::jni

#endif  // HDEMIRBASSMUSIC_ANALYZER_JNI_GUARD_H_
