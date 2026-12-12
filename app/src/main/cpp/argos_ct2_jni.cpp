#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <exception>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "ctranslate2/translator.h"
#include "sentencepiece_processor.h"

#define LOG_TAG "ArgosCT2JNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr size_t kMaxWarmModels = 2;

struct CachedTranslator {
  std::string model_dir;
  std::unique_ptr<ctranslate2::Translator> translator;
  uint64_t last_used_seq = 0;
};

struct CachedSpm {
  std::string path;
  std::unique_ptr<sentencepiece::SentencePieceProcessor> processor;
  uint64_t last_used_seq = 0;
};

std::mutex g_engine_mutex;
std::vector<CachedTranslator> g_translators;
std::vector<CachedSpm> g_spms;
uint64_t g_access_seq = 0;

void ThrowJavaException(JNIEnv* env, const char* msg) {
  jclass exClass = env->FindClass("java/lang/RuntimeException");
  if (exClass != nullptr) {
    env->ThrowNew(exClass, msg);
  }
}

std::string JStringToStdString(JNIEnv* env, jstring jstr) {
  if (jstr == nullptr) return "";
  const char* utf = env->GetStringUTFChars(jstr, nullptr);
  if (utf == nullptr) return "";
  std::string out(utf);
  env->ReleaseStringUTFChars(jstr, utf);
  return out;
}

std::vector<std::string> JStringArrayToVector(JNIEnv* env, jobjectArray arr) {
  std::vector<std::string> out;
  if (arr == nullptr) return out;
  const jsize len = env->GetArrayLength(arr);
  out.reserve(static_cast<size_t>(len));
  for (jsize i = 0; i < len; ++i) {
    auto item = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
    out.push_back(JStringToStdString(env, item));
    if (item != nullptr) env->DeleteLocalRef(item);
  }
  return out;
}

jobjectArray VectorToJStringArray(JNIEnv* env, const std::vector<std::string>& vec) {
  jclass strClass = env->FindClass("java/lang/String");
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(vec.size()), strClass, nullptr);
  if (out == nullptr) return nullptr;
  for (size_t i = 0; i < vec.size(); ++i) {
    jstring jstr = env->NewStringUTF(vec[i].c_str());
    env->SetObjectArrayElement(out, static_cast<jsize>(i), jstr);
    env->DeleteLocalRef(jstr);
  }
  return out;
}

jobjectArray Vector2DToJObjectArray(JNIEnv* env, const std::vector<std::vector<std::string>>& matrix) {
  jclass strArrayClass = env->FindClass("[Ljava/lang/String;");
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(matrix.size()), strArrayClass, nullptr);
  if (out == nullptr) return nullptr;
  for (size_t i = 0; i < matrix.size(); ++i) {
    jobjectArray row = VectorToJStringArray(env, matrix[i]);
    env->SetObjectArrayElement(out, static_cast<jsize>(i), row);
    if (row != nullptr) env->DeleteLocalRef(row);
  }
  return out;
}

sentencepiece::SentencePieceProcessor* EnsureSentencePieceLoaded(const std::string& spm_path) {
  ++g_access_seq;
  for (auto& entry : g_spms) {
    if (entry.path == spm_path && entry.processor != nullptr) {
      entry.last_used_seq = g_access_seq;
      return entry.processor.get();
    }
  }

  if (g_spms.size() >= kMaxWarmModels) {
    auto lru = std::min_element(
      g_spms.begin(),
      g_spms.end(),
      [](const CachedSpm& a, const CachedSpm& b) { return a.last_used_seq < b.last_used_seq; }
    );
    g_spms.erase(lru);
  }

  auto processor = std::make_unique<sentencepiece::SentencePieceProcessor>();
  const auto status = processor->Load(spm_path);
  if (!status.ok()) {
    throw std::runtime_error("Failed to load SentencePiece model (" + spm_path + "): " + status.ToString());
  }
  auto* raw_ptr = processor.get();
  g_spms.push_back(CachedSpm{spm_path, std::move(processor), g_access_seq});
  return raw_ptr;
}

ctranslate2::Translator* EnsureTranslatorLoaded(const std::string& model_dir) {
  ++g_access_seq;
  for (auto& entry : g_translators) {
    if (entry.model_dir == model_dir && entry.translator != nullptr) {
      entry.last_used_seq = g_access_seq;
      return entry.translator.get();
    }
  }

  // Evict least-recently-used translator before loading a new one to keep RAM bounded
  if (g_translators.size() >= kMaxWarmModels) {
    auto lru = std::min_element(
      g_translators.begin(),
      g_translators.end(),
      [](const CachedTranslator& a, const CachedTranslator& b) {
        return a.last_used_seq < b.last_used_seq;
      }
    );
    g_translators.erase(lru);
  }

  ctranslate2::ReplicaPoolConfig pool_config;
  const unsigned int hw = std::thread::hardware_concurrency();
  // Cap to performance cluster threads (2-4) so translation runs fast without spinning all 8 cores
  pool_config.num_threads_per_replica = std::clamp(hw == 0 ? 2u : (hw >= 6 ? 4u : 2u), 2u, 4u);
  pool_config.cpu_core_offset = -1;

  auto translator = std::make_unique<ctranslate2::Translator>(
    model_dir,
    ctranslate2::Device::CPU,
    ctranslate2::ComputeType::DEFAULT,
    std::vector<int>{0},
    false,
    pool_config
  );
  auto* raw_ptr = translator.get();
  g_translators.push_back(CachedTranslator{model_dir, std::move(translator), g_access_seq});
  return raw_ptr;
}

void ClearAllNativeCaches() {
  g_translators.clear();
  g_spms.clear();
}

}  // namespace

extern "C" {

JNIEXPORT jobjectArray JNICALL
Java_com_example_data_offline_ArgosNativeBridge_nativeEncodeSentencePiece(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jSpmModelPath,
    jobjectArray jSentences) {
  try {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    const std::string spm_path = JStringToStdString(env, jSpmModelPath);
    auto* spm = EnsureSentencePieceLoaded(spm_path);

    const std::vector<std::string> sentences = JStringArrayToVector(env, jSentences);
    std::vector<std::vector<std::string>> encoded;
    encoded.reserve(sentences.size());

    for (const auto& sentence : sentences) {
      std::vector<std::string> pieces;
      const auto status = spm->Encode(sentence, &pieces);
      if (!status.ok()) {
        throw std::runtime_error("SentencePiece encode failed: " + status.ToString());
      }
      encoded.push_back(std::move(pieces));
    }

    return Vector2DToJObjectArray(env, encoded);
  } catch (const std::exception& e) {
    LOGE("nativeEncodeSentencePiece error: %s", e.what());
    ThrowJavaException(env, e.what());
    return nullptr;
  } catch (...) {
    LOGE("nativeEncodeSentencePiece unknown error");
    ThrowJavaException(env, "Unknown native error in nativeEncodeSentencePiece");
    return nullptr;
  }
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_data_offline_ArgosNativeBridge_nativeDecodeSentencePiece(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jSpmModelPath,
    jobjectArray jTokenBatches) {
  try {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    const std::string spm_path = JStringToStdString(env, jSpmModelPath);
    auto* spm = EnsureSentencePieceLoaded(spm_path);

    const jsize count = jTokenBatches == nullptr ? 0 : env->GetArrayLength(jTokenBatches);
    std::vector<std::string> decoded;
    decoded.reserve(static_cast<size_t>(count));

    for (jsize i = 0; i < count; ++i) {
      auto row = static_cast<jobjectArray>(env->GetObjectArrayElement(jTokenBatches, i));
      std::vector<std::string> pieces = JStringArrayToVector(env, row);
      if (row != nullptr) env->DeleteLocalRef(row);

      std::string out_text;
      const auto status = spm->Decode(pieces, &out_text);
      if (!status.ok()) {
        throw std::runtime_error("SentencePiece decode failed: " + status.ToString());
      }
      decoded.push_back(std::move(out_text));
    }

    return VectorToJStringArray(env, decoded);
  } catch (const std::exception& e) {
    LOGE("nativeDecodeSentencePiece error: %s", e.what());
    ThrowJavaException(env, e.what());
    return nullptr;
  } catch (...) {
    LOGE("nativeDecodeSentencePiece unknown error");
    ThrowJavaException(env, "Unknown native error in nativeDecodeSentencePiece");
    return nullptr;
  }
}

JNIEXPORT jobjectArray JNICALL
Java_com_example_data_offline_ArgosNativeBridge_nativeTranslateBatch(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jModelDirPath,
    jobjectArray jTokenBatches,
    jstring jTargetPrefix,
    jint beamSize,
    jfloat lengthPenalty,
    jboolean releaseAfter) {
  try {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    const std::string model_dir = JStringToStdString(env, jModelDirPath);
    const std::string target_prefix = JStringToStdString(env, jTargetPrefix);

    const jsize count = jTokenBatches == nullptr ? 0 : env->GetArrayLength(jTokenBatches);
    std::vector<std::vector<std::string>> batch;
    batch.reserve(static_cast<size_t>(count));
    size_t max_src_tokens = 0;
    for (jsize i = 0; i < count; ++i) {
      auto row = static_cast<jobjectArray>(env->GetObjectArrayElement(jTokenBatches, i));
      auto tokens = JStringArrayToVector(env, row);
      max_src_tokens = std::max(max_src_tokens, tokens.size());
      batch.push_back(std::move(tokens));
      if (row != nullptr) env->DeleteLocalRef(row);
    }

    if (batch.empty()) {
      return Vector2DToJObjectArray(env, {});
    }

    auto* translator = EnsureTranslatorLoaded(model_dir);

    ctranslate2::TranslationOptions options;
    options.beam_size = static_cast<size_t>(std::max(1, static_cast<int>(beamSize)));
    options.patience = 1.0f;
    options.length_penalty = lengthPenalty;
    options.coverage_penalty = 0.05f;
    options.repetition_penalty = 1.15f;
    options.no_repeat_ngram_size = 3;
    options.replace_unknowns = true;
    options.num_hypotheses = 1;
    options.return_scores = false;
    options.max_input_length = 1024;
    options.max_decoding_length = std::min<size_t>(512, std::max<size_t>(48, max_src_tokens * 3 + 24));

    std::vector<ctranslate2::TranslationResult> results;
    if (!target_prefix.empty()) {
      std::vector<std::vector<std::string>> prefixes(batch.size(), {target_prefix});
      results = translator->translate_batch(
        batch,
        prefixes,
        options,
        1024,
        ctranslate2::BatchType::Tokens
      );
    } else {
      results = translator->translate_batch(
        batch,
        options,
        1024,
        ctranslate2::BatchType::Tokens
      );
    }

    std::vector<std::vector<std::string>> output_tokens;
    output_tokens.reserve(results.size());
    for (const auto& res : results) {
      if (res.hypotheses.empty()) {
        output_tokens.emplace_back();
      } else {
        output_tokens.push_back(res.output());
      }
    }

    if (releaseAfter == JNI_TRUE) {
      ClearAllNativeCaches();
    }

    return Vector2DToJObjectArray(env, output_tokens);
  } catch (const std::exception& e) {
    LOGE("nativeTranslateBatch error: %s", e.what());
    ThrowJavaException(env, e.what());
    return nullptr;
  } catch (...) {
    LOGE("nativeTranslateBatch unknown error");
    ThrowJavaException(env, "Unknown native error in nativeTranslateBatch");
    return nullptr;
  }
}

JNIEXPORT void JNICALL
Java_com_example_data_offline_ArgosNativeBridge_nativeUnloadAll(
    JNIEnv* /* env */,
    jobject /* thiz */) {
  std::lock_guard<std::mutex> lock(g_engine_mutex);
  ClearAllNativeCaches();
}

}  // extern "C"
