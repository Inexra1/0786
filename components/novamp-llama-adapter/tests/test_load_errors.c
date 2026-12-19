/*
 * Invalid model loading, unload idempotence and error propagation tests.
 * No real model file is required: every case here must fail cleanly.
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <stdio.h>
#include <string.h>
#include <unistd.h>

static void write_file(const char *path, const void *data, size_t len) {
    FILE *f = fopen(path, "wb");
    if (f == NULL) {
        return;
    }
    fwrite(data, 1, len, f);
    fclose(f);
}

static int32_t dummy_cb(void *user, const char *text, int32_t len) {
    (void)user;
    (void)text;
    (void)len;
    return 0;
}

static void test_path_validation(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    NLA_CHECK_EQ_INT(nla_model_load(engine, NULL, NULL), NLA_ERR_INVALID_PATH,
                     "NULL path rejected");
    NLA_CHECK_EQ_INT(nla_model_load(engine, "", NULL), NLA_ERR_INVALID_PATH,
                     "empty path rejected");

    char too_long[NLA_MAX_PATH_BYTES + 2];
    memset(too_long, 'a', sizeof(too_long) - 1);
    too_long[sizeof(too_long) - 1] = '\0';
    NLA_CHECK_EQ_INT(nla_model_load(engine, too_long, NULL), NLA_ERR_INVALID_PATH,
                     "overlong path rejected");

    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "still unloaded");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_nonexistent_model(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    NLA_CHECK_EQ_INT(nla_model_load(engine, "/nonexistent/path/novamp-nope.gguf", NULL),
                     NLA_ERR_LOAD_FAILED, "missing file fails");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "not loaded after failure");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error text present");
    NLA_CHECK(strstr(nla_last_error(engine), "novamp-nope.gguf") != NULL,
              "error text names the path");

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy after failed load");
}

static void test_directory_path(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/tmp", NULL), NLA_ERR_LOAD_FAILED,
                     "directory path fails");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error text present");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_garbage_file(void) {
    const char *path = "/tmp/nla-test-garbage.gguf";
    const char junk[] = "this is definitely not a gguf model file\n";
    write_file(path, junk, sizeof(junk) - 1);

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_ERR_LOAD_FAILED,
                     "garbage file fails");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "not loaded");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error text present");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
    unlink(path);
}

static void test_corrupt_gguf_magic(void) {
    /* Valid magic, truncated/garbage body: must fail during parse, not crash. */
    const char *path = "/tmp/nla-test-corrupt.gguf";
    unsigned char data[64];
    memset(data, 0, sizeof(data));
    data[0] = 'G'; data[1] = 'G'; data[2] = 'U'; data[3] = 'F';
    data[4] = 3; /* version */
    write_file(path, data, sizeof(data));

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_ERR_LOAD_FAILED,
                     "corrupt gguf fails");
    NLA_CHECK(strlen(nla_last_error(engine)) > 0, "error text present");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
    unlink(path);
}

static void test_load_param_validation(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    nla_load_params lp;
    nla_load_params_default(&lp);
    lp.struct_size = 123;
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/tmp/x.gguf", &lp),
                     NLA_ERR_INVALID_ARGUMENT, "bad struct_size rejected");

    nla_load_params_default(&lp);
    lp.context_tokens = NLA_MAX_CONTEXT_TOKENS + 1;
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/tmp/x.gguf", &lp),
                     NLA_ERR_LIMIT_EXCEEDED, "oversized context rejected");

    nla_load_params_default(&lp);
    lp.context_tokens = 8; /* below NLA_MIN_CONTEXT_TOKENS */
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/tmp/x.gguf", &lp),
                     NLA_ERR_LIMIT_EXCEEDED, "undersized context rejected");

    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0, "still unloaded");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_repeated_unload_is_idempotent(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    for (int i = 0; i < 5; ++i) {
        NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload without load");
    }
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_unload_and_generate_after_failed_load(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, "/nonexistent/a.gguf", NULL),
                     NLA_ERR_LOAD_FAILED, "load fails");

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload after failed load");

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 4;
    nla_stop_reason reason = NLA_STOP_REASON_UNSET;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hello", &gp, dummy_cb, NULL, &reason),
                     NLA_ERR_NOT_LOADED, "generate without model reports NOT_LOADED");
    NLA_CHECK_EQ_INT(reason, NLA_STOP_REASON_UNSET, "stop reason untouched");

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

static void test_generate_argument_validation_without_model(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    nla_gen_params gp;
    nla_gen_params_default(&gp);

    /* NULL prompt / NULL callback / bad struct_size / bad ranges are all
     * rejected before the not-loaded check, with explicit statuses. */
    NLA_CHECK_EQ_INT(nla_generate(engine, NULL, &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "NULL prompt");
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", NULL, NULL, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "NULL params");

    gp.struct_size = 7;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "bad struct_size");

    nla_gen_params_default(&gp);
    gp.max_tokens = 0;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "max_tokens=0");

    nla_gen_params_default(&gp);
    gp.max_tokens = NLA_MAX_GENERATION_TOKENS + 1;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "max_tokens over cap");

    nla_gen_params_default(&gp);
    gp.temperature = -1.0f;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "negative temperature");

    nla_gen_params_default(&gp);
    gp.top_k = -5;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "negative top_k");

    nla_gen_params_default(&gp);
    gp.top_p = 1.5f;
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, dummy_cb, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "top_p > 1");

    /* NULL callback is rejected regardless of model state. */
    nla_gen_params_default(&gp);
    NLA_CHECK_EQ_INT(nla_generate(engine, "hi", &gp, NULL, NULL, NULL),
                     NLA_ERR_INVALID_ARGUMENT, "NULL callback");

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

int main(void) {
    nla_run_one("path_validation", test_path_validation);
    nla_run_one("nonexistent_model", test_nonexistent_model);
    nla_run_one("directory_path", test_directory_path);
    nla_run_one("garbage_file", test_garbage_file);
    nla_run_one("corrupt_gguf_magic", test_corrupt_gguf_magic);
    nla_run_one("load_param_validation", test_load_param_validation);
    nla_run_one("repeated_unload_is_idempotent", test_repeated_unload_is_idempotent);
    nla_run_one("unload_and_generate_after_failed_load",
                test_unload_and_generate_after_failed_load);
    nla_run_one("generate_argument_validation_without_model",
                test_generate_argument_validation_without_model);
    return nla_report("test_load_errors");
}
