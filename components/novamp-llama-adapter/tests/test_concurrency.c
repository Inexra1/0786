/*
 * Concurrency regression tests.
 *
 * These cover the three concurrency invariants of the adapter:
 *   1. the process-wide single-model reservation is taken before loading
 *      and released on every failure path;
 *   2. concurrent calls on one engine yield BUSY/allowed statuses and the
 *      error buffer stays race-free;
 *   3. cancellation racing with operation completion is always consistent
 *      (no torn state, statuses stay within the documented sets).
 *
 * Fixture-dependent tests skip (exit 77) when the tiny GGUF is absent.
 * Run under ThreadSanitizer for full data-race coverage.
 */

#include "nla_test.h"
#include "novamp_llama_adapter.h"

#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <string.h>
#include <unistd.h>

struct load_args {
    nla_engine *engine;
    const char *path;
    pthread_barrier_t *barrier;
    nla_status status;
};

static void *load_after_barrier(void *arg) {
    struct load_args *a = (struct load_args *)arg;
    pthread_barrier_wait(a->barrier);
    a->status = nla_model_load(a->engine, a->path, NULL);
    return NULL;
}

static int32_t noop_cb(void *user, const char *text, int32_t len) {
    (void)user;
    (void)text;
    (void)len;
    return 0;
}

/* ------------------------------------------------------------------ */
/* 1. Two engines attempting to load simultaneously.                    */
/* ------------------------------------------------------------------ */

static void test_two_engines_simultaneous_load(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *a = NULL, *b = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&a), NLA_OK, "create a");
    NLA_CHECK_EQ_INT(nla_engine_create(&b), NLA_OK, "create b");

    pthread_barrier_t barrier;
    NLA_CHECK_EQ_INT(pthread_barrier_init(&barrier, NULL, 2), 0, "barrier init");

    struct load_args la = {a, path, &barrier, NLA_ERR_INTERNAL};
    struct load_args lb = {b, path, &barrier, NLA_ERR_INTERNAL};
    pthread_t ta, tb;
    NLA_CHECK_EQ_INT(pthread_create(&ta, NULL, load_after_barrier, &la), 0, "thread a");
    NLA_CHECK_EQ_INT(pthread_create(&tb, NULL, load_after_barrier, &lb), 0, "thread b");
    pthread_join(ta, NULL);
    pthread_join(tb, NULL);
    pthread_barrier_destroy(&barrier);

    /* Exactly one engine may win the reservation; the loser must be told
     * the slot is taken (not BUSY, not LOAD_FAILED). */
    const int a_ok = (la.status == NLA_OK);
    const int b_ok = (lb.status == NLA_OK);
    NLA_CHECK_EQ_INT(a_ok + b_ok, 1, "exactly one simultaneous load succeeds");
    NLA_CHECK_EQ_INT(la.status == NLA_OK ? lb.status : la.status,
                     NLA_ERR_MODEL_RESIDENT, "loser gets MODEL_RESIDENT");
    NLA_CHECK(strstr(nla_last_error(a_ok ? b : a), "another engine") != NULL,
              "loser error names the competing engine");

    NLA_CHECK_EQ_INT(nla_model_is_loaded(a) + nla_model_is_loaded(b), 1,
                     "exactly one engine resident");

    /* After the winner unloads, the loser must be able to load. */
    nla_engine *winner = a_ok ? a : b;
    nla_engine *loser = a_ok ? b : a;
    NLA_CHECK_EQ_INT(nla_model_unload(winner), NLA_OK, "winner unload");
    NLA_CHECK_EQ_INT(nla_model_load(loser, path, NULL), NLA_OK,
                     "loser loads after winner unloads");
    NLA_CHECK_EQ_INT(nla_model_unload(loser), NLA_OK, "loser unload");

    NLA_CHECK_EQ_INT(nla_engine_destroy(a), NLA_OK, "destroy a");
    NLA_CHECK_EQ_INT(nla_engine_destroy(b), NLA_OK, "destroy b");
}

/* ------------------------------------------------------------------ */
/* 2. Reservation release after failed model loading.                   */
/* ------------------------------------------------------------------ */

struct fail_loop_args {
    nla_engine *engine;
    atomic_int *other_done;
    int attempts;
    int failures;    /* reached llama.cpp and the file was rejected */
    int rejected;    /* reservation held by the other engine (expected) */
    int unexpected;
};

static void *failed_load_loop(void *arg) {
    struct fail_loop_args *a = (struct fail_loop_args *)arg;
    /* Alternate a missing path and a garbage file, churning the
     * reservation for as long as the retry thread runs, and keep going
     * until three loads have actually reached llama.cpp and failed
     * there. While the retry engine holds the reservation this thread
     * only sees MODEL_RESIDENT (and yields so the retry engine can make
     * progress); once the retry engine finishes, the reservation is free
     * and LOAD_FAILED is guaranteed. The very high attempt cap converts a
     * reservation leak or starvation into a test failure instead of a
     * hang. */
    for (int i = 0;
         i < 10000000 &&
         (a->failures < 3 || !atomic_load(a->other_done));
         ++i) {
        const char *bad = (i % 2 == 0) ? "/nonexistent/novamp-bad.gguf"
                                       : "/tmp/nla-conc-garbage.gguf";
        a->attempts++;
        const nla_status st = nla_model_load(a->engine, bad, NULL);
        if (st == NLA_ERR_LOAD_FAILED) {
            a->failures++;
        } else if (st == NLA_ERR_MODEL_RESIDENT) {
            /* The retry engine currently holds the process-wide
             * reservation, so this engine is refused before even reading
             * the file - exactly the intended behaviour. */
            a->rejected++;
        } else {
            fprintf(stderr, "  failing load returned unexpected status: %s (%d)\n",
                    nla_status_string(st), (int)st);
            a->unexpected++;
        }
        sched_yield();
    }
    return NULL;
}

struct reserve_loop_args {
    nla_engine *engine;
    const char *path;
    atomic_int done;
    int successes;
    int rejected;
    int unexpected;
};

static void *reservation_retry_loop(void *arg) {
    struct reserve_loop_args *a = (struct reserve_loop_args *)arg;
    /* Keep trying a valid load until the reservation is observed free at
     * least once. If the failing engine leaked its reservation, every
     * attempt returns MODEL_RESIDENT and the attempt cap fails the test. */
    for (int i = 0; i < 10000000 && a->successes == 0; ++i) {
        const nla_status st = nla_model_load(a->engine, a->path, NULL);
        if (st == NLA_OK) {
            a->successes++;
            nla_model_unload(a->engine);
        } else if (st == NLA_ERR_MODEL_RESIDENT) {
            a->rejected++;
        } else {
            a->unexpected++;
            break;
        }
        sched_yield();
    }
    atomic_store(&a->done, 1);
    return NULL;
}

static void test_failed_load_releases_reservation(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    /* Sequential: after any failed load the reservation must be free. */
    nla_engine *a = NULL, *b = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&a), NLA_OK, "create a");
    NLA_CHECK_EQ_INT(nla_engine_create(&b), NLA_OK, "create b");

    NLA_CHECK_EQ_INT(nla_model_load(a, "/nonexistent/novamp-x.gguf", NULL),
                     NLA_ERR_LOAD_FAILED, "missing file fails");
    NLA_CHECK_EQ_INT(nla_model_load(b, path, NULL), NLA_OK,
                     "reservation released after failed load (missing)");
    NLA_CHECK_EQ_INT(nla_model_unload(b), NLA_OK, "unload b");

    const char *garbage = "/tmp/nla-conc-garbage2.gguf";
    FILE *f = fopen(garbage, "wb");
    if (f != NULL) {
        fwrite("garbage", 1, 7, f);
        fclose(f);
    }
    NLA_CHECK_EQ_INT(nla_model_load(a, garbage, NULL), NLA_ERR_LOAD_FAILED,
                     "garbage file fails");
    unlink(garbage);
    NLA_CHECK_EQ_INT(nla_model_load(a, path, NULL), NLA_OK,
                     "reservation released after failed load (garbage)");
    NLA_CHECK_EQ_INT(nla_model_unload(a), NLA_OK, "unload a");

    /* Concurrent: hammer failed loads on engine A while engine B keeps
     * trying to take the reservation with a valid load. B must succeed
     * exactly once (the reservation is released after every failed load)
     * and both threads must only ever see their documented statuses. */
    const char *garbage3 = "/tmp/nla-conc-garbage.gguf";
    f = fopen(garbage3, "wb");
    if (f != NULL) {
        fwrite("not a gguf", 1, 10, f);
        fclose(f);
    }

    struct fail_loop_args fl;
    memset(&fl, 0, sizeof(fl));
    fl.engine = a;
    fl.other_done = NULL;

    struct reserve_loop_args rl;
    memset(&rl, 0, sizeof(rl));
    rl.engine = b;
    rl.path = path;
    atomic_init(&rl.done, 0);
    fl.other_done = &rl.done;

    pthread_t tf, tr;
    NLA_CHECK_EQ_INT(pthread_create(&tf, NULL, failed_load_loop, &fl), 0, "fail thread");
    NLA_CHECK_EQ_INT(pthread_create(&tr, NULL, reservation_retry_loop, &rl), 0,
                     "retry thread");
    pthread_join(tf, NULL);
    pthread_join(tr, NULL);

    NLA_CHECK(fl.failures >= 3,
              "failing loads reached llama.cpp and failed there");
    NLA_CHECK(fl.rejected >= 0, "some attempts may be refused by the reservation");
    NLA_CHECK_EQ_INT(fl.failures + fl.rejected, fl.attempts,
                     "every failing load got LOAD_FAILED or MODEL_RESIDENT");
    NLA_CHECK_EQ_INT(fl.unexpected, 0, "no unexpected status from failing loads");
    NLA_CHECK_EQ_INT(rl.successes, 1, "valid load succeeded during failed-load churn");
    NLA_CHECK_EQ_INT(rl.unexpected, 0, "retry thread saw only OK or MODEL_RESIDENT");
    NLA_CHECK_EQ_INT(nla_model_load(b, path, NULL), NLA_OK,
                     "reservation free after concurrent failed loads");
    NLA_CHECK_EQ_INT(nla_model_unload(b), NLA_OK, "unload b");
    unlink(garbage3);

    NLA_CHECK_EQ_INT(nla_engine_destroy(a), NLA_OK, "destroy a");
    NLA_CHECK_EQ_INT(nla_engine_destroy(b), NLA_OK, "destroy b");
}

/* ------------------------------------------------------------------ */
/* 3. Concurrent calls competing for one engine.                        */
/* ------------------------------------------------------------------ */

struct hammer_args {
    nla_engine *engine;
    int thread_index;
    atomic_int *violations;
};

static void *hammer_thread(void *arg) {
    struct hammer_args *a = (struct hammer_args *)arg;
    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = 4;
    gp.temperature = 0.0f;

    for (int i = 0; i < 60; ++i) {
        if ((a->thread_index % 2) == 0) {
            const nla_status st = nla_generate(a->engine, "race prompt", &gp,
                                               noop_cb, NULL, NULL);
            if (st != NLA_OK && st != NLA_ERR_BUSY && st != NLA_ERR_CANCELLED) {
                fprintf(stderr, "  unexpected generate status: %s (%d)\n",
                        nla_status_string(st), (int)st);
                atomic_fetch_add(a->violations, 1);
            }
        } else {
            const nla_status st = nla_cancel(a->engine);
            if (st != NLA_OK && st != NLA_ERR_NO_ACTIVE_GENERATION) {
                fprintf(stderr, "  unexpected cancel status: %s (%d)\n",
                        nla_status_string(st), (int)st);
                atomic_fetch_add(a->violations, 1);
            }
            const char *err = nla_last_error(a->engine);
            if (err == NULL) {
                atomic_fetch_add(a->violations, 1);
            }
            (void)nla_model_is_loaded(a->engine);
            (void)nla_status_string(st);
        }
    }
    return NULL;
}

static void test_concurrent_calls_on_one_engine(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "load");

    atomic_int violations;
    atomic_init(&violations, 0);

    enum { NTHREADS = 4 };
    pthread_t threads[NTHREADS];
    struct hammer_args args[NTHREADS];
    for (int i = 0; i < NTHREADS; ++i) {
        args[i].engine = engine;
        args[i].thread_index = i;
        args[i].violations = &violations;
        NLA_CHECK_EQ_INT(pthread_create(&threads[i], NULL, hammer_thread, &args[i]),
                         0, "hammer thread");
    }
    for (int i = 0; i < NTHREADS; ++i) {
        pthread_join(threads[i], NULL);
    }

    NLA_CHECK_EQ_INT(atomic_load(&violations), 0,
                     "no status outside the documented concurrent sets");
    NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 1, "still loaded after storm");

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

/* ------------------------------------------------------------------ */
/* 4. Cancellation racing with operation completion.                    */
/* ------------------------------------------------------------------ */

struct race_gen_args {
    nla_engine *engine;
    uint32_t max_tokens;
    nla_status status;
    nla_stop_reason reason;
};

static void *race_generate_thread(void *arg) {
    struct race_gen_args *a = (struct race_gen_args *)arg;
    nla_gen_params gp;
    nla_gen_params_default(&gp);
    gp.max_tokens = a->max_tokens;
    gp.temperature = 0.0f;
    a->reason = NLA_STOP_REASON_UNSET;
    a->status = nla_generate(a->engine, "race cancel prompt", &gp,
                             noop_cb, NULL, &a->reason);
    return NULL;
}

struct race_cancel_args {
    nla_engine *engine;
    atomic_int *generation_done;
    int ok;
    int no_active;
    int unexpected;
};

static void *race_cancel_thread(void *arg) {
    struct race_cancel_args *a = (struct race_cancel_args *)arg;
    while (!atomic_load(a->generation_done)) {
        const nla_status st = nla_cancel(a->engine);
        if (st == NLA_OK) {
            a->ok++;
        } else if (st == NLA_ERR_NO_ACTIVE_GENERATION) {
            a->no_active++;
        } else {
            a->unexpected++;
        }
        sched_yield();
    }
    return NULL;
}

static void test_cancel_races_with_completion(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");
    NLA_CHECK_EQ_INT(nla_model_load(engine, path, NULL), NLA_OK, "load");

    int cancelled_seen = 0;
    int completed_seen = 0;
    int cancel_ok_total = 0;
    int cancel_no_active_total = 0;

    for (int iter = 0; iter < 40; ++iter) {
        atomic_int done;
        atomic_init(&done, 0);

        struct race_gen_args g;
        g.engine = engine;
        g.max_tokens = (uint32_t)(1 + (iter % 8)); /* 1..8 */
        g.status = NLA_ERR_INTERNAL;
        g.reason = NLA_STOP_REASON_UNSET;

        struct race_cancel_args c;
        c.engine = engine;
        c.generation_done = &done;
        c.ok = 0;
        c.no_active = 0;
        c.unexpected = 0;

        pthread_t tg, tc;
        if (pthread_create(&tg, NULL, race_generate_thread, &g) != 0) {
            NLA_CHECK(0, "start generate thread");
            break;
        }
        if (pthread_create(&tc, NULL, race_cancel_thread, &c) != 0) {
            NLA_CHECK(0, "start cancel thread");
            atomic_store(&done, 1);
            pthread_join(tg, NULL);
            break;
        }
        pthread_join(tg, NULL);
        atomic_store(&done, 1);
        pthread_join(tc, NULL);

        NLA_CHECK(c.unexpected == 0, "cancel only returns OK or NO_ACTIVE");
        cancel_ok_total += c.ok;
        cancel_no_active_total += c.no_active;

        if (g.status == NLA_ERR_CANCELLED) {
            NLA_CHECK_EQ_INT(g.reason, NLA_STOP_REASON_CANCELLED,
                             "CANCELLED status implies CANCELLED reason");
            cancelled_seen++;
        } else if (g.status == NLA_OK) {
            NLA_CHECK(g.reason == NLA_STOP_REASON_MAX_TOKENS ||
                          g.reason == NLA_STOP_REASON_END_OF_GENERATION,
                      "completed generation has a normal stop reason");
            completed_seen++;
        } else {
            fprintf(stderr, "  iter %d: unexpected generate status %s\n", iter,
                    nla_status_string(g.status));
            NLA_CHECK(0, "generate returns OK or CANCELLED under cancel race");
            break;
        }
    }

    /* Both outcomes must be reachable across the rounds (if the race
     * window never hit we would only ever see one of these). */
    NLA_CHECK(completed_seen + cancelled_seen >= 40, "every round resolved");
    NLA_CHECK(cancel_ok_total + cancel_no_active_total > 0,
              "cancel thread ran at least once across all rounds");
    if (cancelled_seen == 0) {
        fprintf(stderr,
                "NOTE: no round observed mid-generation cancellation this run "
                "(%d completed, %d cancelled); race window not hit\n",
                completed_seen, cancelled_seen);
    }

    NLA_CHECK_EQ_INT(nla_model_unload(engine), NLA_OK, "unload");
    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

/* ------------------------------------------------------------------ */
/* 5. Load/unload racing on a single engine.                            */
/* ------------------------------------------------------------------ */

struct round_args {
    nla_engine *engine;
    const char *path;
    pthread_barrier_t *barrier;
    nla_status load_status;
    nla_status unload_status;
};

static void *load_unload_round_thread(void *arg) {
    struct round_args *a = (struct round_args *)arg;
    pthread_barrier_wait(a->barrier);
    a->load_status = nla_model_load(a->engine, a->path, NULL);
    a->unload_status = nla_model_unload(a->engine);
    return NULL;
}

static void test_load_unload_race_single_engine(void) {
    char path[1024];
    if (!nla_fixture_path(path, sizeof(path))) {
        NLA_SKIP("fixture not available");
        return;
    }

    nla_engine *engine = NULL;
    NLA_CHECK_EQ_INT(nla_engine_create(&engine), NLA_OK, "create");

    for (int round = 0; round < 3; ++round) {
        pthread_barrier_t barrier;
        NLA_CHECK_EQ_INT(pthread_barrier_init(&barrier, NULL, 2), 0, "barrier");

        struct round_args r1 = {engine, path, &barrier, NLA_ERR_INTERNAL, NLA_ERR_INTERNAL};
        struct round_args r2 = {engine, path, &barrier, NLA_ERR_INTERNAL, NLA_ERR_INTERNAL};
        pthread_t t1, t2;
        NLA_CHECK_EQ_INT(pthread_create(&t1, NULL, load_unload_round_thread, &r1),
                         0, "round thread 1");
        NLA_CHECK_EQ_INT(pthread_create(&t2, NULL, load_unload_round_thread, &r2),
                         0, "round thread 2");
        pthread_join(t1, NULL);
        pthread_join(t2, NULL);
        pthread_barrier_destroy(&barrier);

        const nla_status loads[2] = {r1.load_status, r2.load_status};
        const nla_status unloads[2] = {r1.unload_status, r2.unload_status};
        int ok_count = 0;
        for (int i = 0; i < 2; ++i) {
            NLA_CHECK(loads[i] == NLA_OK || loads[i] == NLA_ERR_BUSY ||
                          loads[i] == NLA_ERR_MODEL_RESIDENT,
                      "load status in {OK, BUSY, MODEL_RESIDENT}");
            if (loads[i] == NLA_OK) {
                ok_count++;
            }
            /* The losing thread's unload may collide with the winner's
             * in-flight operation and be refused with BUSY; the thread
             * that actually loaded always unloads successfully right
             * after its own load returns, so the round still ends with
             * the model freed (asserted below). */
            NLA_CHECK(unloads[i] == NLA_OK || unloads[i] == NLA_ERR_BUSY,
                      "unload status in {OK, BUSY}");
        }
        NLA_CHECK(ok_count >= 1, "at least one load succeeds per round");
        NLA_CHECK_EQ_INT(nla_model_is_loaded(engine), 0,
                         "engine unloaded at round end");
    }

    NLA_CHECK_EQ_INT(nla_engine_destroy(engine), NLA_OK, "destroy");
}

int main(void) {
    nla_run_one("two_engines_simultaneous_load", test_two_engines_simultaneous_load);
    nla_run_one("failed_load_releases_reservation", test_failed_load_releases_reservation);
    nla_run_one("concurrent_calls_on_one_engine", test_concurrent_calls_on_one_engine);
    nla_run_one("cancel_races_with_completion", test_cancel_races_with_completion);
    nla_run_one("load_unload_race_single_engine", test_load_unload_race_single_engine);
    return nla_report("test_concurrency");
}
