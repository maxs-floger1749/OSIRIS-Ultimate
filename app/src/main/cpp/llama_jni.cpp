#include <jni.h>
#include <android/log.h>

#include "llama.h"

#include <algorithm>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#define OSIRIS_LOG_TAG "OSIRIS-JNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, OSIRIS_LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
const llama_vocab * g_vocab = nullptr;
std::once_flag g_backend_once;

constexpr uint32_t CONTEXT_TOKENS = 4096;
constexpr int MAX_GENERATION_TOKENS = 256;

std::string toUtf8(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const jchar * chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    std::string result;
    result.reserve(static_cast<size_t>(length) * 3);

    for (jsize i = 0; i < length; ++i) {
        uint32_t codepoint = chars[i];
        if (codepoint >= 0xD800 && codepoint <= 0xDBFF && i + 1 < length) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                codepoint = 0x10000 + ((codepoint - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            }
        }

        if (codepoint <= 0x7F) {
            result.push_back(static_cast<char>(codepoint));
        } else if (codepoint <= 0x7FF) {
            result.push_back(static_cast<char>(0xC0 | (codepoint >> 6)));
            result.push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
        } else if (codepoint <= 0xFFFF) {
            result.push_back(static_cast<char>(0xE0 | (codepoint >> 12)));
            result.push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
        } else {
            result.push_back(static_cast<char>(0xF0 | (codepoint >> 18)));
            result.push_back(static_cast<char>(0x80 | ((codepoint >> 12) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | ((codepoint >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (codepoint & 0x3F)));
        }
    }

    env->ReleaseStringChars(value, chars);
    return result;
}

jstring toJavaString(JNIEnv * env, const std::string & value) {
    std::u16string utf16;
    utf16.reserve(value.size());

    for (size_t i = 0; i < value.size();) {
        const auto first = static_cast<uint8_t>(value[i]);
        uint32_t codepoint = 0xFFFD;
        size_t count = 1;

        if (first <= 0x7F) {
            codepoint = first;
        } else if ((first & 0xE0) == 0xC0 && i + 1 < value.size()) {
            codepoint = ((first & 0x1F) << 6) |
                (static_cast<uint8_t>(value[i + 1]) & 0x3F);
            count = 2;
        } else if ((first & 0xF0) == 0xE0 && i + 2 < value.size()) {
            codepoint = ((first & 0x0F) << 12) |
                ((static_cast<uint8_t>(value[i + 1]) & 0x3F) << 6) |
                (static_cast<uint8_t>(value[i + 2]) & 0x3F);
            count = 3;
        } else if ((first & 0xF8) == 0xF0 && i + 3 < value.size()) {
            codepoint = ((first & 0x07) << 18) |
                ((static_cast<uint8_t>(value[i + 1]) & 0x3F) << 12) |
                ((static_cast<uint8_t>(value[i + 2]) & 0x3F) << 6) |
                (static_cast<uint8_t>(value[i + 3]) & 0x3F);
            count = 4;
        }

        i += count;
        if (codepoint <= 0xFFFF) {
            utf16.push_back(static_cast<char16_t>(codepoint));
        } else if (codepoint <= 0x10FFFF) {
            codepoint -= 0x10000;
            utf16.push_back(static_cast<char16_t>(0xD800 + (codepoint >> 10)));
            utf16.push_back(static_cast<char16_t>(0xDC00 + (codepoint & 0x3FF)));
        } else {
            utf16.push_back(static_cast<char16_t>(0xFFFD));
        }
    }

    return env->NewString(
        reinterpret_cast<const jchar *>(utf16.data()),
        static_cast<jsize>(utf16.size())
    );
}

void unloadLocked() {
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
}

bool addBatchToken(llama_batch_ext * batch, llama_token token, llama_pos position, bool output) {
    const int32_t index = llama_batch_ext_add_token(batch, 0, token);
    if (index < 0) return false;
    if (!llama_batch_ext_set_pos(batch, index, &position)) return false;
    return !output || llama_batch_ext_set_output_logits(batch, index, true);
}

bool evaluatePrompt(const std::vector<llama_token> & tokens, llama_batch_ext * batch) {
    const uint32_t batchLimit = std::max<uint32_t>(1, llama_n_batch(g_context));
    size_t offset = 0;

    while (offset < tokens.size()) {
        llama_batch_ext_clear(batch);
        const size_t count = std::min<size_t>(batchLimit, tokens.size() - offset);
        for (size_t i = 0; i < count; ++i) {
            const bool last = offset + i + 1 == tokens.size();
            if (!addBatchToken(
                    batch,
                    tokens[offset + i],
                    static_cast<llama_pos>(offset + i),
                    last)) {
                return false;
            }
        }

        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            return false;
        }
        offset += count;
    }
    return true;
}

bool appendTokenPiece(const llama_token token, std::string & output) {
    std::vector<char> buffer(256);
    int32_t count = llama_token_to_piece(g_vocab, token, buffer.data(),
                                         static_cast<int32_t>(buffer.size()), 0, true);
    if (count < 0) {
        buffer.resize(static_cast<size_t>(-count));
        count = llama_token_to_piece(g_vocab, token, buffer.data(),
                                     static_cast<int32_t>(buffer.size()), 0, true);
    }
    if (count < 0) return false;
    output.append(buffer.data(), static_cast<size_t>(count));
    return true;
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osiris_ultimate_LlamaBridge_loadModelNative(
        JNIEnv * env, jobject /* thiz */, jstring modelPath) {
    const std::string path = toUtf8(env, modelPath);
    if (path.empty()) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(g_mutex);
    unloadLocked();
    std::call_once(g_backend_once, [] { llama_backend_init(); });

    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(path.c_str(), modelParams);
    if (g_model == nullptr) {
        LOGE("llama_model_load_from_file failed");
        return JNI_FALSE;
    }

    llama_context_params contextParams = llama_context_default_params();
    contextParams.n_ctx = CONTEXT_TOKENS;
    contextParams.n_batch = 512;
    contextParams.n_ubatch = 256;
    const unsigned int cores = std::thread::hardware_concurrency();
    const int threads = static_cast<int>(std::max(1u, std::min(4u, cores == 0 ? 2u : cores - 1)));
    contextParams.n_threads = threads;
    contextParams.n_threads_batch = threads;

    g_context = llama_init_from_model(g_model, contextParams);
    if (g_context == nullptr) {
        LOGE("llama_init_from_model failed");
        unloadLocked();
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    return g_vocab != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osiris_ultimate_LlamaBridge_generateNative(
        JNIEnv * env, jobject /* thiz */, jstring promptValue) {
    const std::string prompt = toUtf8(env, promptValue);
    if (prompt.empty()) return toJavaString(env, "Пустой запрос.");

    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_context == nullptr || g_vocab == nullptr) {
        return toJavaString(env, "Ошибка: локальная модель не загружена.");
    }

    llama_memory_clear(llama_get_memory(g_context), true);

    const int32_t required = -llama_tokenize(
        g_vocab, prompt.data(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (required <= 0) {
        return toJavaString(env, "Не удалось токенизировать запрос.");
    }

    std::vector<llama_token> promptTokens(static_cast<size_t>(required));
    const int32_t tokenized = llama_tokenize(
        g_vocab, prompt.data(), static_cast<int32_t>(prompt.size()),
        promptTokens.data(), required, true, true);
    if (tokenized < 0) {
        return toJavaString(env, "Не удалось подготовить токены запроса.");
    }

    const uint32_t contextSize = llama_n_ctx(g_context);
    if (promptTokens.size() + MAX_GENERATION_TOKENS >= contextSize) {
        return toJavaString(env, "Слишком длинный контекст. Сократите историю диалога и повторите запрос.");
    }

    llama_batch_ext * batch = llama_batch_ext_init(g_context);
    if (batch == nullptr) {
        return toJavaString(env, "Не удалось выделить память для пакета токенов.");
    }

    if (!evaluatePrompt(promptTokens, batch)) {
        llama_batch_ext_free(batch);
        return toJavaString(env, "llama.cpp не смог обработать входной контекст.");
    }

    llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(samplerParams);
    if (sampler == nullptr) {
        llama_batch_ext_free(batch);
        return toJavaString(env, "Не удалось создать sampler.");
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    output.reserve(2048);
    llama_pos position = static_cast<llama_pos>(promptTokens.size());

    for (int step = 0; step < MAX_GENERATION_TOKENS; ++step) {
        const llama_token next = llama_sampler_sample(sampler, g_context, -1);
        if (llama_vocab_is_eog(g_vocab, next)) break;
        if (!appendTokenPiece(next, output)) {
            output += "\n[Ошибка декодирования токена]";
            break;
        }

        llama_batch_ext_clear(batch);
        if (!addBatchToken(batch, next, position++, true) ||
            llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            output += "\n[Ошибка вычисления следующего токена]";
            break;
        }
    }

    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    if (output.empty()) output = "Модель не вернула текстовый ответ.";
    return toJavaString(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osiris_ultimate_LlamaBridge_unloadModelNative(
        JNIEnv * /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unloadLocked();
}
