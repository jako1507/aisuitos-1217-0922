#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <unistd.h>
#include <fcntl.h>
#include <signal.h>
#include <sys/wait.h>
#include <sys/stat.h>
#include <time.h>
#include <android/log.h>

#define LOG_TAG "AiSuitNative"
#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static long long now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}

static std::string jstr(JNIEnv* env, jstring s) {
    if (s == nullptr) return std::string();
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeCore_nativeVersion(JNIEnv* env, jobject /*thiz*/) {
    return env->NewStringUTF("AiSuit native engine 1.0.2 - C++17 - JNI");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeCore_nativeExec(JNIEnv* env, jobject /*thiz*/,
                                         jstring jWorkDir, jstring jCommand, jint timeoutMs) {
    std::string workDir = jstr(env, jWorkDir);
    std::string command = jstr(env, jCommand);
    if (command.empty()) return env->NewStringUTF("");
    if (timeoutMs < 500) timeoutMs = 500;
    if (timeoutMs > 120000) timeoutMs = 120000;

    int pipefd[2];
    if (pipe(pipefd) != 0) return env->NewStringUTF("native: pipe() failed");

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return env->NewStringUTF("native: fork() failed");
    }

    if (pid == 0) {
        setsid();
        if (!workDir.empty()) {
            if (chdir(workDir.c_str()) != 0) _exit(126);
        }
        close(pipefd[0]);
        dup2(pipefd[1], STDOUT_FILENO);
        dup2(pipefd[1], STDERR_FILENO);
        if (pipefd[1] > STDERR_FILENO) close(pipefd[1]);
        setenv("HOME", workDir.c_str(), 1);
        setenv("TMPDIR", workDir.c_str(), 1);
        execl("/system/bin/sh", "sh", "-c", command.c_str(), (char*) nullptr);
        _exit(127);
    }

    close(pipefd[1]);
    fcntl(pipefd[0], F_SETFL, O_NONBLOCK);

    std::string out;
    out.reserve(8192);
    char buf[4096];
    long long start = now_ms();
    int status = 0;
    bool timedOut = false;
    bool reaped = false;

    while (true) {
        ssize_t n;
        while ((n = read(pipefd[0], buf, sizeof(buf))) > 0) {
            out.append(buf, (size_t) n);
            if (out.size() > 200000) out.erase(0, out.size() - 200000);
        }
        pid_t r = waitpid(pid, &status, WNOHANG);
        if (r == pid) reaped = true;
        if (reaped) {
            while ((n = read(pipefd[0], buf, sizeof(buf))) > 0) {
                out.append(buf, (size_t) n);
                if (out.size() > 200000) out.erase(0, out.size() - 200000);
            }
            break;
        }
        if (now_ms() - start > timeoutMs) {
            timedOut = true;
            kill(-pid, SIGKILL);
            kill(pid, SIGKILL);
            waitpid(pid, &status, 0);
            break;
        }
        usleep(20000);
    }
    close(pipefd[0]);

    if (timedOut) out += "\n[native timeout: process killed]";
    if (reaped && WIFEXITED(status)) {
        int code = WEXITSTATUS(status);
        if (code != 0) {
            char line[64];
            snprintf(line, sizeof(line), "\n[exit code %d]", code);
            out += line;
        }
    }
    ALOGI("exec finished: %zu bytes, timeout=%d", out.size(), timedOut ? 1 : 0);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeCore_nativeFileMeta(JNIEnv* env, jobject /*thiz*/, jstring jPath) {
    std::string path = jstr(env, jPath);
    struct stat st;
    if (stat(path.c_str(), &st) != 0) {
        return env->NewStringUTF("{\"error\":\"stat failed\"}");
    }
    long long size = (long long) st.st_size;
    FILE* f = fopen(path.c_str(), "rb");
    long long lines = 0;
    bool binary = false;
    std::string preview;
    if (f) {
        char buf[8192];
        size_t total = 0;
        size_t n;
        while ((n = fread(buf, 1, sizeof(buf), f)) > 0 && total < 262144) {
            for (size_t i = 0; i < n; i++) {
                unsigned char c = (unsigned char) buf[i];
                if (c == 0) { binary = true; break; }
                if (c == '\n') lines++;
            }
            if (binary) break;
            if (preview.size() < 160) {
                size_t room = 160 - preview.size();
                preview.append(buf, n < room ? n : room);
            }
            total += n;
        }
        fclose(f);
    }
    std::string esc;
    for (size_t i = 0; i < preview.size(); i++) {
        unsigned char c = (unsigned char) preview[i];
        if (c == '"' || c == '\\') { esc += '\\'; esc += (char) c; }
        else if (c == '\n') esc += "\\n";
        else if (c == '\r') esc += "\\r";
        else if (c == '\t') esc += "\\t";
        else if (c < 0x20 || c >= 0x80) { }
        else esc += (char) c;
    }
    std::string ext;
    size_t dot = path.find_last_of('.');
    size_t slash = path.find_last_of('/');
    if (dot != std::string::npos && dot + 1 < path.size() &&
        (slash == std::string::npos || dot > slash)) {
        ext = path.substr(dot + 1);
    }
    std::string json = "{\"size\":" + std::to_string(size) +
                       ",\"lines\":" + std::to_string(lines) +
                       ",\"binary\":" + (binary ? "true" : "false") +
                       ",\"ext\":\"" + ext + "\",\"preview\":\"" + esc + "\"}";
    return env->NewStringUTF(json.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeCore_nativeHash(JNIEnv* env, jobject /*thiz*/, jstring jInput) {
    std::string in = jstr(env, jInput);
    unsigned long long h = 1469598103934665603ULL;
    for (size_t i = 0; i < in.size(); i++) {
        h ^= (unsigned char) in[i];
        h *= 1099511628211ULL;
    }
    char hex[32];
    snprintf(hex, sizeof(hex), "%016llx", h);
    return env->NewStringUTF(hex);
}
