#define RTLD_NOW 2
#define CLOCK_MONOTONIC 1
#define ANDROID_LOG_INFO 4
#define ANDROID_LOG_WARN 5
#define ANDROID_LOG_ERROR 6

#ifndef MXSMB_LOG_EVERY_READ
#define MXSMB_LOG_EVERY_READ 0
#endif

#ifndef MXSMB_SAMPLE_INTERVAL
#define MXSMB_SAMPLE_INTERVAL 32ULL
#endif

#define REPORT_INTERVAL_NS 1000000000ULL

typedef unsigned int u32;
typedef unsigned long long u64;
typedef unsigned char u8;
typedef __SIZE_TYPE__ size_t;

struct smb2_context;
struct smb2fh;
struct timespec { long tv_sec; long tv_nsec; };

struct smb2_read_cb_data {
    struct smb2fh *fh;
    u8 *buf;
    u32 count;
    u64 offset;
};

typedef void (*smb2_command_cb)(struct smb2_context *, int, void *, void *);
typedef int (*read_async_fn)(struct smb2_context *, struct smb2fh *, u8 *, u32, smb2_command_cb, void *);
typedef u32 (*get_max_read_fn)(struct smb2_context *);
typedef int (*log_fn)(int, const char *, const char *, ...);

extern void *dlopen(const char *, int);
extern void *dlsym(void *, const char *);
extern void *malloc(size_t);
extern void free(void *);
extern int clock_gettime(int, struct timespec *);

static void *g_real_handle;
static read_async_fn g_real_read_async;
static get_max_read_fn g_real_get_max_read;
static log_fn g_log;

static u64 g_sequence;
static u32 g_inflight;
static u32 g_max_inflight;
static u32 g_logged_max_read;
static u64 g_last_complete_ns;

static u64 g_window_start_ns;
static u64 g_window_requested;
static u64 g_window_completed;
static u64 g_window_latency_ns;
static u64 g_window_reads;
static u64 g_window_max_gap_us;

#define LOGI(...) do { init_log(); if (g_log) g_log(ANDROID_LOG_INFO, "MXSMB", __VA_ARGS__); } while (0)
#define LOGW(...) do { init_log(); if (g_log) g_log(ANDROID_LOG_WARN, "MXSMB", __VA_ARGS__); } while (0)
#define LOGE(...) do { init_log(); if (g_log) g_log(ANDROID_LOG_ERROR, "MXSMB", __VA_ARGS__); } while (0)

struct read_request {
    smb2_command_cb callback;
    void *callback_data;
    struct smb2fh *fh;
    u32 requested;
    u64 sequence;
    u64 start_ns;
    u64 submit_gap_us;
};

static void init_log(void) {
    if (!g_log) {
        void *handle = dlopen("liblog.so", RTLD_NOW);
        if (handle) g_log = (log_fn)dlsym(handle, "__android_log_print");
    }
}

static u64 now_ns(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return (u64)ts.tv_sec * 1000000000ULL + (u64)ts.tv_nsec;
}

static int resolve_real(void) {
    if (g_real_read_async) return 1;

    if (!g_real_handle) g_real_handle = dlopen("libsmb3.so", RTLD_NOW);
    if (!g_real_handle) {
        LOGE("failed to open real libsmb3.so");
        return 0;
    }

    g_real_read_async = (read_async_fn)dlsym(g_real_handle, "smb2_read_async");
    g_real_get_max_read = (get_max_read_fn)dlsym(g_real_handle, "smb2_get_max_read_size");
    if (!g_real_read_async) {
        LOGE("failed to resolve real smb2_read_async");
        return 0;
    }

    LOGI("SMB diagnostic shim active; real libsmb2=%p read_async=%p get_max_read=%p",
         g_real_handle, (void *)g_real_read_async, (void *)g_real_get_max_read);
    return 1;
}

static void update_max_u32(u32 *value, u32 candidate) {
    u32 current = __atomic_load_n(value, __ATOMIC_RELAXED);
    while (candidate > current &&
           !__atomic_compare_exchange_n(value, &current, candidate, 0, __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {
    }
}

static void update_max_u64(u64 *value, u64 candidate) {
    u64 current = __atomic_load_n(value, __ATOMIC_RELAXED);
    while (candidate > current &&
           !__atomic_compare_exchange_n(value, &current, candidate, 0, __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {
    }
}

static int should_log_read(u64 sequence) {
#if MXSMB_LOG_EVERY_READ
    (void)sequence;
    return 1;
#else
    return sequence <= 16ULL || (sequence % MXSMB_SAMPLE_INTERVAL) == 0ULL;
#endif
}

static void maybe_log_max_read(struct smb2_context *smb2) {
    u32 max_read;
    if (!g_real_get_max_read || __atomic_load_n(&g_logged_max_read, __ATOMIC_RELAXED)) return;
    max_read = g_real_get_max_read(smb2);
    if (__atomic_exchange_n(&g_logged_max_read, 1U, __ATOMIC_RELAXED) == 0U) {
        LOGI("negotiated max_read_size=%u bytes", max_read);
    }
}

static void maybe_report(u64 now) {
    u64 start = __atomic_load_n(&g_window_start_ns, __ATOMIC_RELAXED);
    u64 elapsed_ns;
    u64 requested;
    u64 completed;
    u64 latency_ns;
    u64 reads;
    u64 max_gap_us;
    u64 elapsed_us;
    u64 mbps_x10;
    u64 avg_req;
    u64 avg_done;
    u64 avg_latency_us;
    u32 max_inflight;

    if (!start) {
        u64 zero = 0;
        __atomic_compare_exchange_n(&g_window_start_ns, &zero, now, 0, __ATOMIC_RELAXED, __ATOMIC_RELAXED);
        return;
    }
    if (now <= start || now - start < REPORT_INTERVAL_NS) return;
    if (!__atomic_compare_exchange_n(&g_window_start_ns, &start, now, 0, __ATOMIC_RELAXED, __ATOMIC_RELAXED)) return;

    elapsed_ns = now - start;
    requested = __atomic_exchange_n(&g_window_requested, 0ULL, __ATOMIC_RELAXED);
    completed = __atomic_exchange_n(&g_window_completed, 0ULL, __ATOMIC_RELAXED);
    latency_ns = __atomic_exchange_n(&g_window_latency_ns, 0ULL, __ATOMIC_RELAXED);
    reads = __atomic_exchange_n(&g_window_reads, 0ULL, __ATOMIC_RELAXED);
    max_gap_us = __atomic_exchange_n(&g_window_max_gap_us, 0ULL, __ATOMIC_RELAXED);
    max_inflight = __atomic_load_n(&g_max_inflight, __ATOMIC_RELAXED);

    if (!reads) return;
    elapsed_us = elapsed_ns / 1000ULL;
    mbps_x10 = elapsed_us ? (completed * 80ULL) / elapsed_us : 0ULL;
    avg_req = requested / reads;
    avg_done = completed / reads;
    avg_latency_us = (latency_ns / reads) / 1000ULL;

    LOGI("1s summary reads=%llu requested=%lluB completed=%lluB avg_req=%lluB avg_done=%lluB avg_latency=%lluus throughput=%llu.%lluMbps max_gap=%lluus inflight_now=%u max_inflight=%u",
         reads, requested, completed, avg_req, avg_done, avg_latency_us,
         mbps_x10 / 10ULL, mbps_x10 % 10ULL, max_gap_us,
         __atomic_load_n(&g_inflight, __ATOMIC_RELAXED), max_inflight);
}

static void read_complete(struct smb2_context *smb2, int status, void *command_data, void *private_data) {
    struct read_request *request = (struct read_request *)private_data;
    struct smb2_read_cb_data *read_data = (struct smb2_read_cb_data *)command_data;
    smb2_command_cb callback;
    void *callback_data;
    u64 now = now_ns();
    u64 latency_ns = now >= request->start_ns ? now - request->start_ns : 0ULL;
    u64 latency_us = latency_ns / 1000ULL;
    u64 rate_x10 = (status > 0 && latency_us) ? ((u64)(u32)status * 80ULL) / latency_us : 0ULL;
    u64 offset = read_data ? read_data->offset : ~0ULL;
    u32 returned_count = read_data ? read_data->count : 0U;
    u32 inflight_after = __atomic_sub_fetch(&g_inflight, 1U, __ATOMIC_RELAXED);

    __atomic_store_n(&g_last_complete_ns, now, __ATOMIC_RELAXED);
    __atomic_fetch_add(&g_window_requested, (u64)request->requested, __ATOMIC_RELAXED);
    if (status > 0) __atomic_fetch_add(&g_window_completed, (u64)(u32)status, __ATOMIC_RELAXED);
    __atomic_fetch_add(&g_window_latency_ns, latency_ns, __ATOMIC_RELAXED);
    __atomic_fetch_add(&g_window_reads, 1ULL, __ATOMIC_RELAXED);

    if (status < 0) {
        LOGW("complete #%llu fh=%p status=%d req=%u offset=%llu latency=%lluus inflight=%u",
             request->sequence, (void *)request->fh, status, request->requested,
             offset, latency_us, inflight_after);
    } else if (should_log_read(request->sequence)) {
        LOGI("complete #%llu fh=%p status=%d req=%u cb_count=%u offset=%llu latency=%lluus rate=%llu.%lluMbps submit_gap=%lluus inflight=%u",
             request->sequence, (void *)request->fh, status, request->requested, returned_count,
             offset, latency_us, rate_x10 / 10ULL, rate_x10 % 10ULL,
             request->submit_gap_us, inflight_after);
    }

    maybe_report(now);

    callback = request->callback;
    callback_data = request->callback_data;
    free(request);
    if (callback) callback(smb2, status, command_data, callback_data);
}

__attribute__((visibility("default")))
int smb2_read_async(struct smb2_context *smb2, struct smb2fh *fh, u8 *buf, u32 count,
                    smb2_command_cb callback, void *callback_data) {
    struct read_request *request;
    u64 now;
    u64 last_complete;
    u64 sequence;
    u64 gap_us = 0ULL;
    u32 inflight;
    int result;

    if (!resolve_real()) return -1;
    maybe_log_max_read(smb2);

    now = now_ns();
    last_complete = __atomic_load_n(&g_last_complete_ns, __ATOMIC_RELAXED);
    if (last_complete && now >= last_complete) gap_us = (now - last_complete) / 1000ULL;
    update_max_u64(&g_window_max_gap_us, gap_us);

    request = (struct read_request *)malloc(sizeof(*request));
    if (!request) {
        LOGW("request wrapper allocation failed; forwarding uninstrumented read count=%u", count);
        return g_real_read_async(smb2, fh, buf, count, callback, callback_data);
    }

    sequence = __atomic_add_fetch(&g_sequence, 1ULL, __ATOMIC_RELAXED);
    inflight = __atomic_add_fetch(&g_inflight, 1U, __ATOMIC_RELAXED);
    update_max_u32(&g_max_inflight, inflight);

    request->callback = callback;
    request->callback_data = callback_data;
    request->fh = fh;
    request->requested = count;
    request->sequence = sequence;
    request->start_ns = now;
    request->submit_gap_us = gap_us;

    if (should_log_read(sequence)) {
        LOGI("submit #%llu fh=%p req=%u submit_gap=%lluus inflight=%u",
             sequence, (void *)fh, count, gap_us, inflight);
    }

    result = g_real_read_async(smb2, fh, buf, count, read_complete, request);
    if (result < 0) {
        __atomic_sub_fetch(&g_inflight, 1U, __ATOMIC_RELAXED);
        LOGW("submit #%llu failed immediately status=%d req=%u", sequence, result, count);
        free(request);
    }
    return result;
}
