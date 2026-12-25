// JNI bridge between OpenVPN 3 Core and com.tools.myvpnopen.openvpn.OpenVpnCore.
//
// Strings cross the boundary as UTF-8 byte arrays: NewStringUTF() aborts the
// process on input that is not valid "modified UTF-8", and log lines or server
// messages are not under our control.

#include <jni.h>
#include <android/log.h>

#include <memory>
#include <string>
#include <vector>

#include "ovpncli.hpp"

using namespace openvpn;

namespace {

constexpr const char *TAG = "ovpn-jni";

JavaVM *g_vm = nullptr;

struct
{
    jclass byte_array_cls;
    jmethodID on_event, on_log, protect, tun_new, tun_remote, tun_address, tun_reroute,
        tun_route, tun_exclude, tun_dns, tun_search, tun_mtu, tun_session, tun_family,
        tun_proxy, tun_establish, tun_teardown, local_networks;
} g;

// Gives the current thread a JNIEnv, attaching it only when it has none.
class Env
{
  public:
    Env()
    {
        if (g_vm->GetEnv(reinterpret_cast<void **>(&env_), JNI_VERSION_1_6) == JNI_EDETACHED)
            attached_ = g_vm->AttachCurrentThread(&env_, nullptr) == JNI_OK;
        // Callbacks run inside one endless native call, so local references
        // are never freed for us unless we open a frame.
        if (env_)
            env_->PushLocalFrame(32);
    }
    ~Env()
    {
        if (env_)
            env_->PopLocalFrame(nullptr);
        if (attached_)
            g_vm->DetachCurrentThread();
    }
    JNIEnv *operator->() const { return env_; }
    JNIEnv *get() const { return env_; }

    // A Java exception must never unwind through the core.
    bool failed() const
    {
        if (!env_->ExceptionCheck())
            return false;
        env_->ExceptionDescribe();
        env_->ExceptionClear();
        return true;
    }

  private:
    JNIEnv *env_ = nullptr;
    bool attached_ = false;
};

jbyteArray to_java(JNIEnv *env, const std::string &s)
{
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a)
        env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

std::string to_cpp(JNIEnv *env, jbyteArray a)
{
    if (!a)
        return {};
    std::string s(static_cast<size_t>(env->GetArrayLength(a)), '\0');
    env->GetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jobjectArray to_java(JNIEnv *env, const std::vector<std::string> &v)
{
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(v.size()), g.byte_array_cls, nullptr);
    if (!out)
        return nullptr;
    for (size_t i = 0; i < v.size(); ++i)
    {
        jbyteArray item = to_java(env, v[i]);
        env->SetObjectArrayElement(out, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
    }
    return out;
}

std::string flag(bool b)
{
    return b ? "1" : "0";
}

ClientAPI::Config make_config(const std::string &content, bool legacy)
{
    ClientAPI::Config c;
    c.content = content;
    c.guiVersion = "MyVpnOpen 1.0";
    // Keep the tun device up while reconnecting so that nothing leaks.
    c.tunPersist = true;
    // Android < 13 cannot exclude routes, so let the core compute includes.
    c.enableRouteEmulation = true;
    // A full tunnel whose server pushes no DNS would otherwise resolve nothing.
    c.googleDnsFallback = true;
    if (legacy)
    {
        c.enableNonPreferredDCAlgorithms = true;
        c.enableLegacyAlgorithms = true;
        c.tlsCertProfileOverride = "legacy-default";
        c.compressionMode = "asym";
    }
    return c;
}

class Client : public ClientAPI::OpenVPNClient
{
  public:
    Client(JNIEnv *env, jobject peer) : peer_(env->NewGlobalRef(peer)) {}
    ~Client() override
    {
        Env env;
        env->DeleteGlobalRef(peer_);
    }

    bool pause_on_connection_timeout() override { return false; }

    void event(const ClientAPI::Event &e) override
    {
        Env env;
        env->CallVoidMethod(peer_, g.on_event, to_java(env.get(), e.name), to_java(env.get(), e.info), e.error, e.fatal);
        env.failed();
    }
    void acc_event(const ClientAPI::AppCustomControlMessageEvent &) override {}
    void log(const ClientAPI::LogInfo &l) override
    {
        Env env;
        env->CallVoidMethod(peer_, g.on_log, to_java(env.get(), l.text));
        env.failed();
    }

    void external_pki_cert_request(ClientAPI::ExternalPKICertRequest &r) override
    {
        r.error = true;
        r.errorText = "external PKI is not supported";
    }
    void external_pki_sign_request(ClientAPI::ExternalPKISignRequest &r) override
    {
        r.error = true;
        r.errorText = "external PKI is not supported";
    }

    bool socket_protect(openvpn_io::detail::socket_type socket, std::string, bool) override
    {
        Env env;
        const bool ok = env->CallBooleanMethod(peer_, g.protect, static_cast<jint>(socket));
        return !env.failed() && ok;
    }

    bool tun_builder_new() override { return call_bool(g.tun_new); }
    bool tun_builder_set_remote_address(const std::string &a, bool v6) override { return call_str(g.tun_remote, a, v6); }
    bool tun_builder_add_address(const std::string &a, int prefix, const std::string &, bool v6, bool) override
    {
        return call_str(g.tun_address, a, prefix, v6);
    }
    bool tun_builder_reroute_gw(bool v4, bool v6, unsigned int) override
    {
        return call_bool(g.tun_reroute, v4, v6);
    }
    bool tun_builder_add_route(const std::string &a, int prefix, int, bool v6) override
    {
        return call_str(g.tun_route, a, prefix, v6);
    }
    bool tun_builder_exclude_route(const std::string &a, int prefix, int, bool v6) override
    {
        return call_str(g.tun_exclude, a, prefix, v6);
    }
    bool tun_builder_set_dns_options(const DnsOptions &dns) override
    {
        // Android takes plain resolver addresses only. The servers are ordered
        // by priority; use the first one that has addresses on port 53.
        for (const auto &server : dns.servers)
        {
            bool added = false;
            for (const auto &addr : server.second.addresses)
            {
                if (addr.port != 0 && addr.port != 53)
                    continue;
                if (!call_str(g.tun_dns, addr.address))
                    return false;
                added = true;
            }
            if (added)
            {
                for (const auto &d : server.second.domains)
                    call_str(g.tun_search, d.domain);
                break;
            }
        }
        for (const auto &d : dns.search_domains)
            call_str(g.tun_search, d.domain);
        return true;
    }
    bool tun_builder_set_mtu(int mtu) override { return call_bool(g.tun_mtu, static_cast<jint>(mtu)); }
    bool tun_builder_set_session_name(const std::string &n) override { return call_str(g.tun_session, n); }
    bool tun_builder_set_allow_family(int af, bool allow) override
    {
        return call_bool(g.tun_family, static_cast<jint>(af), allow);
    }
    // Pushed web proxy settings are optional: accept what Android can express.
    bool tun_builder_add_proxy_bypass(const std::string &) override { return true; }
    bool tun_builder_set_proxy_auto_config_url(const std::string &) override { return true; }
    bool tun_builder_set_proxy_http(const std::string &h, int port) override { return call_str(g.tun_proxy, h, port); }
    bool tun_builder_set_proxy_https(const std::string &, int) override { return true; }
    bool tun_builder_add_wins_server(const std::string &) override { return true; }

    int tun_builder_establish() override
    {
        Env env;
        const jint fd = env->CallIntMethod(peer_, g.tun_establish);
        return env.failed() ? -1 : fd;
    }
    void tun_builder_teardown(bool disconnect) override
    {
        Env env;
        env->CallVoidMethod(peer_, g.tun_teardown, disconnect);
        env.failed();
    }
    std::vector<std::string> tun_builder_get_local_networks(bool v6) override
    {
        Env env;
        std::vector<std::string> out;
        auto arr = static_cast<jobjectArray>(env->CallObjectMethod(peer_, g.local_networks, v6));
        if (env.failed() || !arr)
            return out;
        for (jsize i = 0, n = env->GetArrayLength(arr); i < n; ++i)
        {
            auto item = static_cast<jbyteArray>(env->GetObjectArrayElement(arr, i));
            out.push_back(to_cpp(env.get(), item));
            env->DeleteLocalRef(item);
        }
        return out;
    }

  private:
    template <typename... A>
    bool call_bool(jmethodID m, A... args)
    {
        Env env;
        const bool ok = env->CallBooleanMethod(peer_, m, args...);
        return !env.failed() && ok;
    }
    template <typename... A>
    bool call_str(jmethodID m, const std::string &s, A... args)
    {
        Env env;
        const bool ok = env->CallBooleanMethod(peer_, m, to_java(env.get(), s), args...);
        return !env.failed() && ok;
    }

    jobject peer_;
};

Client *client(jlong h)
{
    return reinterpret_cast<Client *>(h);
}

jlong n_create(JNIEnv *env, jobject self)
{
    try
    {
        return reinterpret_cast<jlong>(new Client(env, self));
    }
    catch (const std::exception &e)
    {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "create: %s", e.what());
        return 0;
    }
}

void n_destroy(JNIEnv *, jobject, jlong h)
{
    delete client(h);
}

// Order must match OpenVpnCore.ProfileInfo.
jobjectArray n_eval(JNIEnv *env, jclass, jbyteArray content, jboolean legacy)
{
    std::vector<std::string> out;
    try
    {
        ClientAPI::OpenVPNClientHelper helper;
        const ClientAPI::EvalConfig e = helper.eval_config(make_config(to_cpp(env, content), legacy));
        out = {flag(e.error), e.message, e.friendlyName.empty() ? e.profileName : e.friendlyName,
               flag(e.autologin), flag(e.externalPki), e.userlockedUsername, e.staticChallenge,
               flag(e.staticChallengeEcho), flag(e.privateKeyPasswordRequired),
               e.remoteHost, e.remotePort, e.remoteProto};
    }
    catch (const std::exception &e)
    {
        out = {"1", e.what(), "", "0", "0", "", "", "0", "0", "", "", ""};
    }
    return to_java(env, out);
}

// Blocks until the session ends. Returns {error, status, message}.
jobjectArray n_connect(JNIEnv *env, jobject, jlong h, jbyteArray content, jboolean legacy,
                       jbyteArray user, jbyteArray pass, jbyteArray key_pass,
                       jbyteArray response, jbyteArray cookie)
{
    std::vector<std::string> out;
    try
    {
        ClientAPI::Config cfg = make_config(to_cpp(env, content), legacy);
        cfg.privateKeyPassword = to_cpp(env, key_pass);
        const ClientAPI::EvalConfig e = client(h)->eval_config(cfg);
        if (e.error)
            return to_java(env, std::vector<std::string>{"1", "CONFIG_ERROR", e.message});

        ClientAPI::ProvideCreds creds;
        creds.username = to_cpp(env, user);
        creds.password = to_cpp(env, pass);
        creds.response = to_cpp(env, response);
        creds.dynamicChallengeCookie = to_cpp(env, cookie);
        ClientAPI::Status s = client(h)->provide_creds(creds);
        if (!s.error)
            s = client(h)->connect();
        out = {flag(s.error), s.status, s.message};
    }
    catch (const std::exception &e)
    {
        out = {"1", "EXCEPTION", e.what()};
    }
    return to_java(env, out);
}

void n_stop(JNIEnv *, jobject, jlong h)
{
    client(h)->stop();
}

void n_pause(JNIEnv *env, jobject, jlong h, jbyteArray reason)
{
    client(h)->pause(to_cpp(env, reason));
}

void n_resume(JNIEnv *, jobject, jlong h)
{
    client(h)->resume();
}

void n_reconnect(JNIEnv *, jobject, jlong h, jint seconds)
{
    client(h)->reconnect(seconds);
}

jlongArray n_stats(JNIEnv *env, jobject, jlong h)
{
    const ClientAPI::TransportStats s = client(h)->transport_stats();
    const jlong v[] = {s.bytesIn, s.bytesOut};
    jlongArray out = env->NewLongArray(2);
    if (out)
        env->SetLongArrayRegion(out, 0, 2, v);
    return out;
}

jobjectArray n_info(JNIEnv *env, jobject, jlong h)
{
    const ClientAPI::ConnectionInfo i = client(h)->connection_info();
    return to_java(env, std::vector<std::string>{i.vpnIp4, i.vpnIp6, i.serverHost, i.serverIp, i.serverPort, i.serverProto});
}

// Returns {challenge, echo, responseRequired}, or null when it is not a challenge.
jobjectArray n_challenge(JNIEnv *env, jclass, jbyteArray cookie)
{
    ClientAPI::DynamicChallenge dc;
    if (!ClientAPI::OpenVPNClientHelper::parse_dynamic_challenge(to_cpp(env, cookie), dc))
        return nullptr;
    return to_java(env, std::vector<std::string>{dc.challenge, flag(dc.echo), flag(dc.responseRequired)});
}

jbyteArray n_self_test(JNIEnv *env, jclass)
{
    try
    {
        ClientAPI::OpenVPNClientHelper helper;
        return to_java(env, helper.crypto_self_test());
    }
    catch (const std::exception &e)
    {
        return to_java(env, std::string("FAILED: ") + e.what());
    }
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *)
{
    g_vm = vm;
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK)
        return JNI_ERR;

    jclass c = env->FindClass("com/tools/myvpnopen/openvpn/OpenVpnCore");
    if (!c)
        return JNI_ERR;
    g.byte_array_cls = static_cast<jclass>(env->NewGlobalRef(env->FindClass("[B")));

    const struct
    {
        jmethodID *id;
        const char *name, *sig;
    } callbacks[] = {
        {&g.on_event, "onEvent", "([B[BZZ)V"},
        {&g.on_log, "onLog", "([B)V"},
        {&g.protect, "protect", "(I)Z"},
        {&g.tun_new, "tunNew", "()Z"},
        {&g.tun_remote, "tunSetRemote", "([BZ)Z"},
        {&g.tun_address, "tunAddAddress", "([BIZ)Z"},
        {&g.tun_reroute, "tunRerouteGateway", "(ZZ)Z"},
        {&g.tun_route, "tunAddRoute", "([BIZ)Z"},
        {&g.tun_exclude, "tunExcludeRoute", "([BIZ)Z"},
        {&g.tun_dns, "tunAddDns", "([B)Z"},
        {&g.tun_search, "tunAddSearchDomain", "([B)Z"},
        {&g.tun_mtu, "tunSetMtu", "(I)Z"},
        {&g.tun_session, "tunSetSession", "([B)Z"},
        {&g.tun_family, "tunAllowFamily", "(IZ)Z"},
        {&g.tun_proxy, "tunSetHttpProxy", "([BI)Z"},
        {&g.tun_establish, "tunEstablish", "()I"},
        {&g.tun_teardown, "tunTeardown", "(Z)V"},
        {&g.local_networks, "localNetworks", "(Z)[[B"},
    };
    for (const auto &cb : callbacks)
        if (!(*cb.id = env->GetMethodID(c, cb.name, cb.sig)))
            return JNI_ERR;

    const JNINativeMethod natives[] = {
        {"nCreate", "()J", reinterpret_cast<void *>(n_create)},
        {"nDestroy", "(J)V", reinterpret_cast<void *>(n_destroy)},
        {"nEval", "([BZ)[[B", reinterpret_cast<void *>(n_eval)},
        {"nConnect", "(J[BZ[B[B[B[B[B)[[B", reinterpret_cast<void *>(n_connect)},
        {"nStop", "(J)V", reinterpret_cast<void *>(n_stop)},
        {"nPause", "(J[B)V", reinterpret_cast<void *>(n_pause)},
        {"nResume", "(J)V", reinterpret_cast<void *>(n_resume)},
        {"nReconnect", "(JI)V", reinterpret_cast<void *>(n_reconnect)},
        {"nStats", "(J)[J", reinterpret_cast<void *>(n_stats)},
        {"nInfo", "(J)[[B", reinterpret_cast<void *>(n_info)},
        {"nChallenge", "([B)[[B", reinterpret_cast<void *>(n_challenge)},
        {"nSelfTest", "()[B", reinterpret_cast<void *>(n_self_test)},
    };
    if (env->RegisterNatives(c, natives, sizeof(natives) / sizeof(natives[0])) != JNI_OK)
        return JNI_ERR;
    return JNI_VERSION_1_6;
}
