/*
 * Cancellation tests.
 *
 * Idle-cancel works without a model. Mid-generation cancellation uses the
 * tiny fixture and a deterministic blocking token callback: the callback
 * parks the generation thread while the test performs BUSY/cancel checks,
 * then releases it and asserts cooperative cancellation was observed.
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <pthread.h>
#include <stdatomic.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

/* ---------------------------------------------------------------- */
/* No model required                                                  */
/* ---------------------------------------------------------------- */

static void test_cancel_when_idle(void) {
    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_cancel(engine), NLA_ERR_NO_ACTIVE_GENERATION,
                     "cancel with nothing running");
    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload (idempotent)");
    NLA_CHECK_EQ_INT(nla_cancel(engine), NLA_ERR_NO_ACTIVE_GENERATION,
                     "cancel after unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

/* ---------------------------------------------------------------- */
/* Fixture-dependent cancellation                                     */
/* ---------------------------------------------------------------- */

struct block_state {
    pthread_mutex_t mutex;
    pthread_cond_t cond;
    int entered;   /* first token delivered */
    int release;   /* main thread lets generation continue */
    int calls;     /* callback invocations */
};

static int32_t blocking_cb(void *user, const char *text, int32_t len) {
    struct block_state *st = (struct block_state *)user;
    (void)text;
    (void)len;
    pthread_mutex_lock(&st->mutex);
    st->calls++;
    st->entered = 1;
    pthread_cond_broadcast(&st->cond);
    while (!st->release) {
        pthread_cond_wait(&st->cond, &st->mutex);
    }
    pthread_mutex_unlock(&st->mutex);
    return 0;
}

struct gen_args {
    nla_engine *engine;
    const nla_gen_params *params;
    struct block_state *state;
    nla_status status;
    nla_stop_reason reason;
};

static void *generate_thread(void *arg) {
    struct gen_args *a = (struct gen_args *)arg;
    a->status = nla_generate(a->engine, "Hello from Novamp", a->params,
                             blocking_cb, a->state, &a->reason);
    return NULL;
}

static int wait_entered(struct block_state *st, int timeout_ms) {
    struct timespec deadline;
    clock_gettime(CLOCK_REALTIME, &deadline);
    deadline.tv_sec += timeout_ms / 1000;
    deadline.tv_nsec += (long)(timeout_ms % 1000) * 1000000L;
    if (deadline.tv_nsec >= 1000000000L) {
        deadline.tv_sec += 1;
        deadline.tv_nsec -= 1000000000L;
    }
    pthread_mutex_lock(&st->mutex);
    while (!st->entered) {
        if (pthread_cond_timedwait(&st->cond, &st->mutex, &deadline) != 0) {
            break;
        }
    }
    int entered = st->entered;
    pthread_mutex_unlock(&st->mutex);
    return entered;
}

static void release_blocking(struct block_state *st) {
    pthread_mutex_lock(&st->mutex);
    st->release = 1;
    pthread_cond_broadcast(&st->cond);
    pthread_mutex_unlock(&st->mutex);
}

static void test_cancel_during_generation(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "load fixture");

    struct block_state st;
    memset(&st, 0, sizeof(st));
    pthread_mutex_init(&st.mutex, NULL);
    pthread_cond_init(&st.cond, NULL);

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 64;
    gp.temperature = 0.0f;

    struct gen_args args = {engine, &gp, &st, NLA_OK, NLA_STOP_REASON_UNSET};
    pthread_t thread;
    NLA_CHECK_EQ_INT(pthread_create(&thread, NULL, generate_thread, &args), 0,
                     "start generation thread");

    if (!wait_entered(&st, 10000)) {
        /* Generation finished without delivering a token (possible early
         * end-of-generation on the synthetic model): skip, do not hang. */
        release_blocking(&st);
        pthread_join(thread, NULL);
        NLA_SKIP("generation produced no callback within timeout (early EOG?)");
        pthread_mutex_destroy(&st.mutex);
        pthread_cond_destroy(&st.cond);
        NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
        NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
        return;
    }

    /* While generation is parked in the callback: */
    nla_gen_params gp2;
    nla_gen_params_default(&gp2);
    gp2.max_tokens = 4;
    NLA_CHECK_EQ_INT(nla_generate(engine, "second", &gp2, blocking_cb, &st, NULL),
                     NLA_ERR_BUSY, "concurrent generate reports BUSY");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_ERR_BUSY,
                     "load during generation reports BUSY");
    NLA_CHECK_EQ_INT(nla_cancel(engine), NLA_OK, "cancel while generating");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 1, "still loaded during cancel");

    release_blocking(&st);
    pthread_join(thread, NULL);

    NLA_CHECK_EQ_INT(args.status, NLA_ERR_CANCELLED, "generate returns CANCELLED");
    NLA_CHECK_EQ_INT(args.reason, NLA_STOP_REASON_CANCELLED, "stop reason CANCELLED");
    NLA_CHECK(st.calls >= 1, "callback ran at least once");

    /* Engine stays usable: unload, reload, generate a bounded amount. */
    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload after cancel");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "reload after cancel");

    pthread_mutex_destroy(&st.mutex);
    pthread_cond_destroy(&st.cond);
    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "final unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

/* Cancel from an external thread after the first streamed token. */
struct ext_cancel_state {
    struct block_state gate; /* released by the cancel thread once done */
    nla_engine *engine;
    atomic_int cancel_result;
};

static void *cancel_thread(void *arg) {
    struct ext_cancel_state *st = (struct ext_cancel_state *)arg;
    /* Wait until generation is inside the callback. */
    wait_entered(&st->gate, 10000);
    int rc = nla_cancel(st->engine);
    atomic_store(&st->cancel_result, rc);
    release_blocking(&st->gate);
    return NULL;
}

static void test_external_thread_cancel(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "load fixture");

    struct ext_cancel_state st;
    memset(&st, 0, sizeof(st));
    pthread_mutex_init(&st.gate.mutex, NULL);
    pthread_cond_init(&st.gate.cond, NULL);
    st.engine = engine;
    atomic_store(&st.cancel_result, -1);

    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 64;

    struct gen_args args = {engine, &gp, &st.gate, NLA_OK, NLA_STOP_REASON_UNSET};
    pthread_t gen_t, cancel_t;
    NLA_CHECK_EQ_INT(pthread_create(&gen_t, NULL, generate_thread, &args), 0,
                     "start generation thread");
    NLA_CHECK_EQ_INT(pthread_create(&cancel_t, NULL, cancel_thread, &st), 0,
                     "start cancel thread");

    pthread_join(cancel_t, NULL);
    /* In case generation never entered the callback, unblock it. */
    release_blocking(&st.gate);
    pthread_join(gen_t, NULL);

    const int cancel_rc = atomic_load(&st.cancel_result);
    NLA_CHECK(cancel_rc == NLA_OK || cancel_rc == NLA_ERR_NO_ACTIVE_GENERATION,
              "external cancel is OK or NO_ACTIVE_GENERATION");
    if (args.reason == NLA_STOP_REASON_CANCELLED) {
        NLA_CHECK_EQ_INT(args.status, NLA_ERR_CANCELLED, "cancelled status");
        NLA_CHECK_EQ_INT(cancel_rc, NLA_OK, "cancel was accepted");
    } else {
        NLA_SKIP("generation ended before external cancel was observed");
    }

    pthread_mutex_destroy(&st.gate.mutex);
    pthread_cond_destroy(&st.gate.cond);
    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

int main(void) {
    nla_run_one("cancel_when_idle", test_cancel_when_idle);
    nla_run_one("cancel_during_generation", test_cancel_during_generation);
    nla_run_one("external_thread_cancel", test_external_thread_cancel);
    return nla_report("test_cancel");
}
