/*
 * Minimal single-file test harness for the Novamp llama.cpp adapter tests.
 * Exit codes: 0 = pass, 1 = failure, 77 = skipped (ctest SKIP_RETURN_CODE).
 *
 * Usage:
 *   NLA_TEST(name) { NLA_CHECK(cond, "message"); ... }
 *   int main(void) { return nla_run_all(argc-less); }
 */

#ifndef NLA_TEST_H
#define NLA_TEST_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int nla_checks_run = 0;
static int nla_checks_failed = 0;
static int nla_tests_run = 0;
static int nla_tests_failed = 0;
static int nla_skips = 0;

#define NLA_CHECK(cond, msg)                                                  \
    do {                                                                      \
        nla_checks_run++;                                                     \
        if (!(cond)) {                                                        \
            nla_checks_failed++;                                              \
            fprintf(stderr, "  FAIL %s:%d: %s (%s)\n", __FILE__, __LINE__,    \
                    (msg), #cond);                                            \
        }                                                                     \
    } while (0)

#define NLA_CHECK_EQ_INT(a, b, msg)                                           \
    do {                                                                      \
        long long _a = (long long)(a), _b = (long long)(b);                   \
        nla_checks_run++;                                                     \
        if (_a != _b) {                                                       \
            nla_checks_failed++;                                              \
            fprintf(stderr, "  FAIL %s:%d: %s (got %lld, want %lld)\n",       \
                    __FILE__, __LINE__, (msg), _a, _b);                       \
        }                                                                     \
    } while (0)

#define NLA_SKIP(msg)                                                         \
    do {                                                                      \
        nla_skips++;                                                          \
        fprintf(stdout, "  SKIP: %s\n", (msg));                               \
    } while (0)

typedef void (*nla_test_fn)(void);

static inline void nla_run_one(const char *name, nla_test_fn fn) {
    nla_tests_run++;
    int before = nla_checks_failed;
    fprintf(stdout, "RUN  %s\n", name);
    fn();
    if (nla_checks_failed > before) {
        nla_tests_failed++;
        fprintf(stdout, "FAIL %s\n", name);
    } else {
        fprintf(stdout, "PASS %s\n", name);
    }
}

static inline int nla_report(const char *suite) {
    fprintf(stdout, "\n%s: %d tests, %d checks, %d failures, %d skips\n",
            suite, nla_tests_run, nla_checks_run, nla_checks_failed, nla_skips);
    if (nla_checks_failed > 0) {
        return 1;
    }
    return 0;
}

/* Returns 1 when the compiled-in fixture path is available. */
static inline int nla_fixture_path(char *out, size_t out_len) {
#ifdef NLA_TEST_FIXTURE
    if (NLA_TEST_FIXTURE[0] == '\0') {
        return 0;
    }
    snprintf(out, out_len, "%s", NLA_TEST_FIXTURE);
    {
        FILE *f = fopen(out, "rb");
        if (f == NULL) {
            return 0;
        }
        fclose(f);
        return 1;
    }
#else
    (void)out;
    (void)out_len;
    return 0;
#endif
}

#endif /* NLA_TEST_H */
