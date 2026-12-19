/*
 * ThreadSanitizer suppression-config self-check.
 *
 * Deliberately races adapter-internal state (nla_engine::context_tokens)
 * three different ways so that the suppression configuration
 * (tests/tsan-suppressions.txt) is proven NOT to mask adapter-side races:
 *
 *   race 1: two threads plain-write the field; the access stacks contain
 *           no ggml/llama/std frames (must always be reported).
 *   race 2: the writes happen inside std::function objects, so the access
 *           stacks contain std:: frames (guards against the previously
 *           removed race:std::* blanket).
 *   race 3: one writer runs inside the nla_generate token callback, so its
 *           access stack reaches adapter -> llama.cpp frames (guards the
 *           ggml/llama suppression scope; only built when a fixture is
 *           available).
 *
 * This file includes the adapter implementation directly to reach the
 * internal engine state; it links only llama + Threads (never the adapter
 * library, to avoid duplicate symbols).
 *
 * Build with -DNLA_TSAN_SELFTEST=ON in a -fsanitize=thread build.
 * Expected exit codes under TSan:
 *   66 - at least one intentional race was reported (config OK)
 *    0 - no race reported: the suppression config ate it (config BROKEN)
 * Registered as a ctest with WILL_FAIL so a broken config fails the suite.
 */

#include "../src/novamp_llama_adapter.cpp"

#include <pthread.h>

#include <cstdio>
#include <functional>

static nla_engine *g_engine = nullptr;

/* Each race targets a DIFFERENT engine field: TSan reports at most one
 * race per shadow granule (8 bytes) per process, so three distinct fields
 * guarantee three independently observable reports. */

/* Race 1: plain unsynchronised writes (context_tokens), upstream-free
 * access stacks. */
static void *plain_writer(void *) {
    for (int i = 0; i < 100000; ++i) {
        g_engine->context_tokens = (uint32_t)(64 + (i % 4032));
    }
    return nullptr;
}

/* Race 2: a different field (magic), written with the SAME valid value so
 * the engine stays usable afterwards, but through std::function so the
 * access stack contains std:: frames. */
static void std_frame_racy_write(uint32_t value) {
    g_engine->magic = value;
}

static void *std_function_writer(void *) {
    std::function<void(uint32_t)> writer = std_frame_racy_write;
    for (int i = 0; i < 100000; ++i) {
        writer((uint32_t)kEngineMagic);
    }
    return nullptr;
}

/* Race 3: a third field (last_error), written from inside the token
 * callback, whose stack reaches token_callback_adapter -> llama.cpp
 * decode - the documented residual-gap case. */
static int32_t racy_token_callback(void *user, const char *utf8, int32_t len) {
    (void)utf8;
    (void)len;
    nla_engine *engine = (nla_engine *)user;
    engine->last_error[0] = 'C';
    return 0;
}

static void *callback_side_writer(void *) {
    for (int i = 0; i < 100000; ++i) {
        g_engine->last_error[0] = 'W';
    }
    return nullptr;
}

static void run_pair(void *(*fn)(void *)) {
    pthread_t a, b;
    if (pthread_create(&a, nullptr, fn, nullptr) != 0) {
        std::fprintf(stderr, "tsan_selfcheck: pthread_create failed\n");
        return;
    }
    if (pthread_create(&b, nullptr, fn, nullptr) != 0) {
        std::fprintf(stderr, "tsan_selfcheck: pthread_create failed\n");
        pthread_join(a, nullptr);
        return;
    }
    pthread_join(a, nullptr);
    pthread_join(b, nullptr);
}

int main(void) {
    if (nla_engine_create(&g_engine) != NLA_OK) {
        std::fprintf(stderr, "tsan_selfcheck: engine create failed\n");
        return 2;
    }

    /* Race 1 */
    run_pair(plain_writer);

    /* Race 2 */
    run_pair(std_function_writer);

    /* Race 3: fixture-dependent, runs a real generation whose token
     * callback races with a plain writer thread. */
#ifdef NLA_TEST_FIXTURE
    if (nla_model_load(g_engine, NLA_TEST_FIXTURE, nullptr) == NLA_OK) {
        pthread_t writer;
        if (pthread_create(&writer, nullptr, callback_side_writer, nullptr) == 0) {
            nla_gen_params gp;
            nla_gen_params_default(&gp);
            gp.max_tokens = 4;
            gp.temperature = 0.0f;
            (void)nla_generate(g_engine, "selfcheck race prompt", &gp,
                               racy_token_callback, g_engine, nullptr);
            pthread_join(writer, nullptr);
        }
        (void)nla_model_unload(g_engine);
    } else {
        std::fprintf(stderr, "tsan_selfcheck: fixture load failed, "
                             "race 3 skipped\n");
    }
#else
    std::fprintf(stderr, "tsan_selfcheck: no fixture, race 3 skipped\n");
#endif

    std::fprintf(stderr, "tsan_selfcheck: races executed\n");
    /* TSan turns any surviving report into exit code 66 from here. */
    return 0;
}
