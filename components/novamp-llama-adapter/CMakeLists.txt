# Novamp AI - native llama.cpp inference adapter.
#
# Builds the adapter as a static library against a pinned llama.cpp source
# checkout (see README.md). The llama.cpp source is never vendored into this
# repository; pass its location explicitly:
#
#   cmake -S components/novamp-llama-adapter -B <build-dir> \
#         -DLLAMA_CPP_SOURCE_DIR=/path/to/llama.cpp-075e6c75...
#
# CPU-only by construction: every GPU backend is forced off below.

cmake_minimum_required(VERSION 3.20)
project(novamp-llama-adapter LANGUAGES C CXX)

set(CMAKE_C_STANDARD 99)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_CPP_SOURCE_DIR "" CACHE PATH "Path to the pinned llama.cpp source checkout")
if(NOT LLAMA_CPP_SOURCE_DIR)
    message(FATAL_ERROR "LLAMA_CPP_SOURCE_DIR is required (pinned llama.cpp checkout)")
endif()
if(NOT EXISTS "${LLAMA_CPP_SOURCE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "LLAMA_CPP_SOURCE_DIR does not contain a llama.cpp CMakeLists.txt: ${LLAMA_CPP_SOURCE_DIR}")
endif()

# --- Build only the llama library from the pinned source, CPU-only. -----
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP      OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD     OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL        OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS     OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS    OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE  OFF CACHE BOOL "" FORCE)
set(GGML_CPU     ON  CACHE BOOL "" FORCE)
set(GGML_VULKAN  OFF CACHE BOOL "" FORCE)
set(GGML_CUDA    OFF CACHE BOOL "" FORCE)
set(GGML_HIP     OFF CACHE BOOL "" FORCE)
set(GGML_METAL   OFF CACHE BOOL "" FORCE)
set(GGML_WEBGPU  OFF CACHE BOOL "" FORCE)
set(GGML_BLAS    OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_LTO     OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE  OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_CPP_SOURCE_DIR}" "${CMAKE_BINARY_DIR}/_llama.cpp" EXCLUDE_FROM_ALL)

# --- The adapter ---------------------------------------------------------
add_library(novamp_llama_adapter STATIC
    src/novamp_llama_adapter.cpp
)
target_include_directories(novamp_llama_adapter
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
)
target_link_libraries(novamp_llama_adapter PUBLIC llama)
find_package(Threads REQUIRED)
target_link_libraries(novamp_llama_adapter PUBLIC Threads::Threads)
target_compile_options(novamp_llama_adapter PRIVATE -Wall -Wextra)

# --- Tests ---------------------------------------------------------------
option(NLA_BUILD_TESTS "Build the adapter host tests" ON)
if(NLA_BUILD_TESTS)
    enable_testing()

    set(NLA_TEST_FIXTURE "${CMAKE_BINARY_DIR}/fixtures/tiny-test-model.gguf")
    find_package(Python3 COMPONENTS Interpreter QUIET)

    if(Python3_Interpreter_FOUND)
        add_custom_command(
            OUTPUT "${NLA_TEST_FIXTURE}"
            COMMAND ${CMAKE_COMMAND} -E make_directory "${CMAKE_BINARY_DIR}/fixtures"
            COMMAND "${Python3_EXECUTABLE}"
                    "${CMAKE_CURRENT_SOURCE_DIR}/tests/make_tiny_gguf.py"
                    --gguf-py "${LLAMA_CPP_SOURCE_DIR}/gguf-py"
                    --vocab-gguf "${LLAMA_CPP_SOURCE_DIR}/models/ggml-vocab-llama-spm.gguf"
                    --output "${NLA_TEST_FIXTURE}"
            DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/tests/make_tiny_gguf.py"
                    "${LLAMA_CPP_SOURCE_DIR}/models/ggml-vocab-llama-spm.gguf"
            COMMENT "Generating tiny synthetic GGUF test fixture"
            VERBATIM
        )
        add_custom_target(nla_test_fixture DEPENDS "${NLA_TEST_FIXTURE}")
        set(NLA_HAVE_FIXTURE TRUE)
    else()
        message(WARNING "Python3 not found: fixture-dependent tests will be skipped")
        set(NLA_HAVE_FIXTURE FALSE)
    endif()

    foreach(t IN ITEMS test_lifecycle test_load_errors test_generate_bounds test_cancel test_generation test_concurrency)
        add_executable(${t} tests/${t}.c)
        target_link_libraries(${t} PRIVATE novamp_llama_adapter)
        target_compile_options(${t} PRIVATE -Wall -Wextra)
        if(NLA_HAVE_FIXTURE)
            add_dependencies(${t} nla_test_fixture)
            target_compile_definitions(${t} PRIVATE
                NLA_TEST_FIXTURE="${NLA_TEST_FIXTURE}")
        endif()
        add_test(NAME ${t} COMMAND ${t})
        set_tests_properties(${t} PROPERTIES SKIP_RETURN_CODE 77)
    endforeach()

    # Intentional-race probe for the ThreadSanitizer suppression config
    # (build only in TSan configurations: cmake -DNLA_TSAN_SELFTEST=ON).
    # It must be REPORTED (non-zero TSan exit) under
    # tests/tsan-suppressions.txt, hence WILL_FAIL: if the suppressions
    # ever mask an adapter-side race, this test fails.
    option(NLA_TSAN_SELFTEST "Build the intentional-race TSan self-check" OFF)
    if(NLA_TSAN_SELFTEST)
        add_executable(tsan_selfcheck tests/tsan_selfcheck.cpp)
        target_include_directories(tsan_selfcheck
            PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/include)
        target_link_libraries(tsan_selfcheck PRIVATE llama Threads::Threads)
        target_compile_options(tsan_selfcheck PRIVATE -Wall -Wextra)
        if(NLA_HAVE_FIXTURE)
            add_dependencies(tsan_selfcheck nla_test_fixture)
            target_compile_definitions(tsan_selfcheck PRIVATE
                NLA_TEST_FIXTURE="${NLA_TEST_FIXTURE}")
        endif()
        add_test(NAME tsan_selfcheck COMMAND tsan_selfcheck)
        set_tests_properties(tsan_selfcheck PROPERTIES WILL_FAIL TRUE)
    endif()
endif()
