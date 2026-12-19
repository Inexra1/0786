/*
 * Adapter initialization and destruction tests (no model file required).
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <string.h>

static void test_api_version_and_status_strings(void) {
    NLA_CHECK_EQ_INT(nla_api_version(), NLA_API_VERSION, "api version");
    for (int s = NLA_OK; s <= NLA_ERR_INTERNAL; ++s) {
        const char *text = nla_status_string((nla_status)s);
        NLA_CHECK(text != NULL && strlen(text) > 0, "status string non-empty");
    }
    NLA_CHECK(nla_status_string((nla_status)9999) != NULL, "unknown status has fallback");
    NLA_CHECK(strcmp(nla_status_string(NLA_OK), "ok") == 0, "ok string");
}

static void test_create_and_destroy(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK(engine != NULL, "handle non-NULL");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "fresh engine has no model");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_create_rejects_null_out(void) {
    NLA_CHECK_EQ_INT(nla_engine_create(NULL), NLA_ERR_INVALID_ARGUMENT,
                     "create(NULL) rejected");
}

static void test_destroy_rejects_null(void) {
    NLA_CHECK_EQ_INT(nla_engine_destroy(NULL), NLA_ERR_INVALID_HANDLE,
                     "destroy(NULL) rejected");
}

static void test_null_handle_ops_rejected(void) {
    NLA_CHECK_EQ_INT(nla_model_load(NULL, "/tmp/x.gguf", NULL), NLA_ERR_INVALID_HANDLE,
                     "load(NULL) rejected");
    NLA_CHECK_EQ_INT(nla_model_unload(NULL), NLA_ERR_INVALID_HANDLE,
                     "unload(NULL) rejected");
    NLA_CHECK_EQ_INT(nla_generate(NULL, "hi", NULL, NULL, NULL, NULL),
                     NLA_ERR_INVALID_HANDLE, "generate(NULL) rejected");
    NLA_CHECK_EQ_INT(nla_cancel(NULL), NLA_ERR_INVALID_HANDLE, "cancel(NULL) rejected");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(NULL), 0, "is_loaded(NULL) is 0");
    NLA_CHECK(strcmp(nla_last_error(NULL), "") == 0, "last_error(NULL) empty");
}

static void test_repeated_create_destroy_cycles(void) {
    for (int i = 0; i < 5; ++i) {
        nla_engine *engine = NULL;
        NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "cycle create");
        NLA_CHECK(engine != NULL, "cycle handle");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "cycle destroy");
    }
}

static void test_concurrent_engines_can_exist(void) {
    nla_engine *a = NULL, *b = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&a), NLA_OK, "create a");
    NLA_CHECK_EQ_INT(nla_engine_create(&b), NLA_OK, "create b");
    NLA_CHECK(a != NULL && b != NULL && a != b, "distinct handles");
    NLA_CHECK_EQ_INT(nla_engine_destroy(a), NLA_OK, "destroy a");
    NLA_CHECK_EQ_INT(nla_engine_destroy(b), NLA_OK, "destroy b");
}

static void test_param_defaults(void) {
    nla_load_params lp;
    memset(&lp, 0xAB, sizeof(lp));
    nla_load_params_default(&lp);
    NLA_CHECK_EQ_INT(lp.struct_size, sizeof(nla_load_params), "load struct_size");
    NLA_CHECK_EQ_INT(lp.context_tokens, 0, "context default 0 (=adapter default)");
    NLA_CHECK_EQ_INT(lp.n_threads, 0, "threads default 0 (=llama.cpp default)");

    nla_gen_params gp;
    memset(&gp, 0xAB, sizeof(gp));
    nla_gen_params_default(&gp);
    NLA_CHECK_EQ_INT(gp.struct_size, sizeof(nla_gen_params), "gen struct_size");
    NLA_CHECK(gp.max_tokens >= 1 && gp.max_tokens <= NLA_MAX_GENERATION_TOKENS,
              "default max_tokens within bounds");
    NLA_CHECK(gp.temperature >= 0.0f, "default temperature >= 0");

    /* NULL is tolerated (no write). */
    nla_load_params_default(NULL);
    nla_gen_params_default(NULL);
}

int main(void) {
    nla_run_one("api_version_and_status_strings", test_api_version_and_status_strings);
    nla_run_one("create_and_destroy", test_create_and_destroy);
    nla_run_one("create_rejects_null_out", test_create_rejects_null_out);
    nla_run_one("destroy_rejects_null", test_destroy_rejects_null);
    nla_run_one("null_handle_ops_rejected", test_null_handle_ops_rejected);
    nla_run_one("repeated_create_destroy_cycles", test_repeated_create_destroy_cycles);
    nla_run_one("concurrent_engines_can_exist", test_concurrent_engines_can_exist);
    nla_run_one("param_defaults", test_param_defaults);
    return nla_report("test_lifecycle");
}
