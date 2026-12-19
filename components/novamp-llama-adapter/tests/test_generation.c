/*
 * End-to-end tests against the tiny synthetic GGUF fixture: loading,
 * bounded generation, stop reasons, callback stop, repeated load/unload,
 * single-resident enforcement and error propagation.
 *
 * Everything here is skipped (exit 77) when the fixture was not built.
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <string.h>

struct collect {
    int calls;
    int bytes;
    int stop_after; /* >0: return non-zero once calls reaches this */
    int saw_nonempty;
};

static int32_t collect_cb(void *user, const char *text, int32_t len) {
    struct collect *c = (struct collect *)user;
    c->calls++;
    c->bytes += len;
    if (len > 0 && text != NULL) {
        c->saw_nonempty = 1;
    }
    if (c->stop_after > 0 && c->calls >= c->stop_after) {
        return 1;
    }
    return 0;
}

static int load_fixture(nla_engine *engine, char *path, size_t path_len) {
    if (!nla_fixture_path(path, path_len)) {
        return 0;
    }
    if (nla_model_load(engine, path, NULL) != NLA_OK) {
        fprintf(stderr, "  fixture load failed: %s\n", nla_last_error(engine));
        return 0;
    }
    return 1;
}

static void test_load_unload_single_resident(void) {
    char path[1024];
    nla_engine *a = NULL, *b = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&a), NLA_OK, "create a");
    NLA_CHECK_EQ_INT(nla_engine_create(&b), NLA_OK, "create b");

    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(a), NLA_OK, "destroy a");
        NLA_CHECK_EQ_INT(nla_engine_destroy(b), NLA_OK, "destroy b");
        return;
    }

    NLA_CHECK_EQ_INT(nla_model_load(a, path, NULL), NLA_OK, "first load");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(a), 1, "a reports loaded");

    /* Same engine, already resident. */
    NLA_CHECK_EQ_INT(nla_model_load(a, path, NULL), NLA_ERR_MODEL_RESIDENT,
                     "second load on same engine rejected");
    /* Different engine in the same process. */
    NLA_CHECK_EQ_INT(nla_model_load(b, path, NULL), NLA_ERR_MODEL_RESIDENT,
                     "load on other engine rejected while resident");
    NLA_CHECK(strlen(nla_last_error(b)) > 0, "resident error text set");

    NLA_CHECK_EQ_INT(nla_model_unload(a), NLA_OK, "unload a");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(a), 0, "a reports unloaded");
    NLA_CHECK_EQ_INT(nla_model_unload(a), NLA_OK, "repeated unload a");

    /* The process-wide slot is free again. */
    NLA_CHECK_EQ_INT(nla_model_load(b, path, NULL), NLA_OK, "b load after a unload");
    NLA_CHECK_EQ_INT(nla_model_unload(b), NLA_OK, "unload b");

    NLA_CHECK_EQ_INT(nla_engine_destroy(a), NLA_OK, "destroy a");
    NLA_CHECK_EQ_INT(nla_engine_destroy(b), NLA_OK, "destroy b");
}

static void test_destroy_while_loaded(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    if (!load_fixture(engine, path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK,
                     "destroy while model resident");
}

static void test_bounded_generation(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    if (!load_fixture(engine, path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 8;
    gp.temperature = 0.0f; /* greedy: deterministic on this host */

    struct collect c;
    memset(&c, 0, sizeof(c));
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    const nla_status st = nla_generate(engine, "The quick brown fox jumps",
                                       &gp, collect_cb, &c, &reason);
    NLA_CHECK_EQ_INT(st, NLA_OK, "generation succeeds");
    NLA_CHECK(reason == NLA_STOP_REASON_MAX_TOKENS ||
                  reason == NLA_STOP_REASON_END_OF_GENERATION,
              "stop reason is MAX_TOKENS or END_OF_GENERATION");
    NLA_CHECK(c.calls <= (int)gp.max_tokens, "never exceeds max_tokens");
    if (reason == NLA_STOP_REASON_MAX_TOKENS) {
        NLA_CHECK_EQ_INT(c.calls, (int)gp.max_tokens,
                         "MAX_TOKENS implies exactly max_tokens callbacks");
    }
    if (reason == NLA_STOP_REASON_END_OF_GENERATION) {
        NLA_CHECK(c.calls < (int)gp.max_tokens,
                  "EOG stops before max_tokens");
    }
    NLA_CHECK(strlen(nla_last_error(engine)) == 0, "no error after success");

    /* A second call with a smaller cap must produce fewer-or-equal pieces. */
    struct collect c2;
    memset(&c2, 0, sizeof(c2));
    gp.max_tokens = 3;
    nla_stop_reason reason2 = NLA_STOP_REASON_UNSET;
    NLA_CHECK_EQ_INT(nla_generate(engine, "Hello", &gp, collect_cb, &c2, &reason2),
                     NLA_OK, "second generation succeeds");
    NLA_CHECK(c2.calls <= 3, "second call respects its cap");

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_callback_can_stop_early(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    if (!load_fixture(engine, path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 32;

    struct collect c;
    memset(&c, 0, sizeof(c));
    c.stop_after = 1;
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    const nla_status st = nla_generate(engine, "Stop me early", &gp,
                                       collect_cb, &c, &reason);
    if (reason == NLA_STOP_REASON_END_OF_GENERATION && c.calls == 0) {
        NLA_SKIP("synthetic model ended before first callback");
    } else {
        NLA_CHECK_EQ_INT(st, NLA_OK, "early stop is not an error");
        NLA_CHECK_EQ_INT(reason, NLA_STOP_REASON_CALLBACK_REQUESTED,
                         "stop reason CALLBACK_REQUESTED");
        NLA_CHECK_EQ_INT(c.calls, 1, "stopped after first token");
    }

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_temperature_sampling_stays_bounded(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    if (!load_fixture(engine, path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 16;
    gp.temperature = 0.9f;
    gp.top_k = 40;
    gp.top_p = 0.95f;
    gp.seed = 42;

    struct collect c;
    memset(&c, 0, sizeof(c));
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    const nla_status st = nla_generate(engine, "Random sampling path", &gp,
                                       collect_cb, &c, &reason);
    NLA_CHECK_EQ_INT(st, NLA_OK, "sampled generation succeeds");
    NLA_CHECK(c.calls <= 16, "sampling respects max_tokens");
    NLA_CHECK(reason == NLA_STOP_REASON_MAX_TOKENS ||
                  reason == NLA_STOP_REASON_END_OF_GENERATION,
              "valid stop reason under sampling");

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_repeated_load_unload_generate_cycles(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 4;

    for (int i = 0; i < 3; ++i) {
        NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "cycle load");
        NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 1, "cycle loaded");
        struct collect c;
        memset(&c, 0, sizeof(c));
        nla_stop_reason reason = NLA_STOP_REASON_UNSET;
        NLA_CHECK_EQ_INT(nla_generate(engine, "cycle prompt", &gp, collect_cb, &c, &reason),
                         NLA_OK, "cycle generate");
        NLA_CHECK(c.calls <= 4, "cycle bounded");
        NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "cycle unload");
        NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "cycle extra unload");
        NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "cycle unloaded");
    }

    /* After all those cycles a generate without a model reports NOT_LOADED. */
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    NLA_CHECK_EQ_INT(nla_generate(engine, "gone", &gp, collect_cb, NULL, &reason),
                     NLA_ERR_NOT_LOADED, "generate after final unload");

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_error_text_cleared_between_calls(void) {
    char path[1024];
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    /* A failure populates last_error... */
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/nonexistent/nope.gguf", NULL),
                     NLA_ERR_LOAD_FAILED, "failing load");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error populated");

    if (!load_fixture(engine, path, sizeof(path))) {
        NLA_SKIP("fixture not available (cannot verify error clearing)");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }
    /* ...and a successful load clears it. */
    NLA_CHECK(strlen(nla_last_error(engine)) == 0, "error cleared on success");
    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

int main(void) {
    nla_run_one("load_unload_single_resident", test_load_unload_single_resident);
    nla_run_one("destroy_while_loaded", test_destroy_while_loaded);
    nla_run_one("bounded_generation", test_bounded_generation);
    nla_run_one("callback_can_stop_early", test_callback_can_stop_early);
    nla_run_one("temperature_sampling_stays_bounded",
                test_temperature_sampling_stays_bounded);
    nla_run_one("repeated_load_unload_generate_cycles",
                test_repeated_load_unload_generate_cycles);
    nla_run_one("error_text_cleared_between_calls",
                test_error_text_cleared_between_calls);
    return nla_report("test_generation");
}
