/*
 * Generation-bound tests. Argument-side bounds run without a model;
 * context-fit bounds require the tiny fixture and are skipped without it.
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <string.h>

static int32_t counting_cb(void *user, const char *text, int32_t len) {
    int *count = (int *)user;
    (void)text;
    (void)len;
    if (count != NULL) {
        (*count)++;
    }
    return 0;
}

static void test_prompt_byte_limit_without_model(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    /* Exactly at the cap: passes the byte check, then reports not-loaded. */
    static char at_cap[NLA_MAX_PROMPT_BYTES + 1];
    memset(at_cap, 'a', NLA_MAX_PROMPT_BYTES);
    at_cap[NLA_MAX_PROMPT_BYTES] = '\0';

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 4;

    NLA_CHECK_EQ_INT(nla_generate(engine, at_cap, &gp, counting_cb, NULL, NULL),
                     NLA_ERR_NOT_LOADED, "prompt at cap passes byte check");

    /* One byte over the cap: rejected as LIMIT before anything else. */
    static char over_cap[NLA_MAX_PROMPT_BYTES + 2];
    memset(over_cap, 'a', NLA_MAX_PROMPT_BYTES + 1);
    over_cap[NLA_MAX_PROMPT_BYTES + 1] = '\0';

    NLA_CHECK_EQ_INT(nla_generate(engine, over_cap, &gp, counting_cb, NULL, NULL),
                     NLA_ERR_LIMIT_EXCEEDED, "prompt over cap rejected");

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_stop_reason_unset_without_model(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    nla_gen_params gp;
    nla_gen_params_default(&gp);
    nla_stop_reason reason = (nla_stop_reason)42;
    int count = 0;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hello", &gp, counting_cb, &count, &reason),
                     NLA_ERR_NOT_LOADED, "not loaded");
    NLA_CHECK_EQ_INT(reason, NLA_STOP_REASON_UNSET, "reason reset on entry");
    NLA_CHECK_EQ_INT(count, 0, "callback never ran");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

/*
 * Fixture-dependent: prompt tokens + max_tokens must fit the resident
 * context or the call fails with NLA_ERR_LIMIT_EXCEEDED and does no work.
 */
static void test_context_fit_limit_with_fixture(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    nla_load_params lp;
    nla_load_params_default(&lp);
    lp.context_tokens = NLA_MIN_CONTEXT_TOKENS; /* 64: deliberately tight */
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, &lp), NLA_OK, "load");

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = NLA_MIN_CONTEXT_TOKENS; /* 64 + prompt > 64 always */
    int count = 0;
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    NLA_CHECK_EQ_INT(nla_generate(engine, "Hello world", &gp, counting_cb, &count, &reason),
                     NLA_ERR_LIMIT_EXCEEDED, "prompt+max exceeding context rejected");
    NLA_CHECK_EQ_INT(count, 0, "no output produced");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error text explains the limit");

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

int main(void) {
    nla_run_one("prompt_byte_limit_without_model", test_prompt_byte_limit_without_model);
    nla_run_one("stop_reason_unset_without_model", test_stop_reason_unset_without_model);
    nla_run_one("context_fit_limit_with_fixture", test_context_fit_limit_with_fixture);
    return nla_report("test_generate_bounds");
}
