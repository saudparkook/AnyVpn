// The secret of the app that hermit configurations are sealed with. HERMIT_KEY comes from
// hermit.properties, which is not in the repository. Only its masked form is in the library:
// that stops a search for it, not somebody who runs the code in a debugger.
#include <jni.h>
#include <cstdint>

namespace {

constexpr int nibble(char c) {
    return c >= '0' && c <= '9' ? c - '0' : c - 'a' + 10;
}

constexpr uint32_t next(uint32_t s) {
    s ^= s << 13;
    s ^= s >> 17;
    s ^= s << 5;
    return s;
}

struct Masked {
    uint8_t b[32];
};

constexpr uint32_t SEED = 0x9d3a51c7u;

constexpr Masked mask(const char *hex) {
    Masked m{};
    uint32_t s = SEED;
    for (int i = 0; i < 32; i++) {
        s = next(s);
        m.b[(i * 11 + 5) & 31] = static_cast<uint8_t>((nibble(hex[2 * i]) << 4 | nibble(hex[2 * i + 1])) ^ (s >> 9));
    }
    return m;
}

static_assert(sizeof(HERMIT_KEY) == 65, "hermit.key must be 64 hexadecimal digits");
constexpr Masked MASKED = mask(HERMIT_KEY);

}  // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_tools_myvpnopen_hermit_HermitKeys_app(JNIEnv *env, jclass) {
    // Volatile: otherwise the compiler does the work and stores the result.
    const volatile uint8_t *in = MASKED.b;
    volatile uint32_t seed = SEED;
    uint32_t s = seed;
    jbyte out[32];
    for (int i = 0; i < 32; i++) {
        s = next(s);
        out[i] = static_cast<jbyte>(in[(i * 11 + 5) & 31] ^ (s >> 9));
    }
    jbyteArray a = env->NewByteArray(32);
    if (a != nullptr) env->SetByteArrayRegion(a, 0, 32, out);
    volatile jbyte *wipe = out;
    for (int i = 0; i < 32; i++) wipe[i] = 0;
    return a;
}
