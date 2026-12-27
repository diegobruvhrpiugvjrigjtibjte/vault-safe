// Windows Hello for Vault Safe: a small module loaded by the app itself (src/main/biometrics.mjs).
//   run(["check"])                 -> "ok"
//   run(["create", name])          -> "ok <public key, SPKI, base64>"
//   run(["sign", name, base64])    -> "ok <signature, base64>"
//   run(["delete", name])          -> "ok"
// Errors: "error cancelled | changed | busy | unavailable". The private key never leaves the TPM / Windows.
#include <windows.h>
#include <string>
#include <vector>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Security.Credentials.h>
#include <winrt/Windows.Security.Cryptography.h>
#include <winrt/Windows.Security.Cryptography.Core.h>
#include <winrt/Windows.Storage.Streams.h>

using namespace winrt;
using namespace winrt::Windows::Foundation;
using namespace winrt::Windows::Security::Credentials;
using namespace winrt::Windows::Security::Cryptography;

// ---- the few functions of Node-API used here (stable ABI), taken from the program that loads the module
extern "C" {
typedef struct napi_env__* napi_env; typedef struct napi_value__* napi_value; typedef struct napi_deferred__* napi_deferred;
typedef struct napi_async_work__* napi_async_work; typedef struct napi_callback_info__* napi_callback_info; typedef int napi_status;
typedef napi_value (*napi_callback)(napi_env, napi_callback_info);
typedef void (*napi_execute)(napi_env, void*); typedef void (*napi_complete)(napi_env, napi_status, void*);
}
#define API(ret, name, ...) static ret (*name)(__VA_ARGS__) = reinterpret_cast<ret (*)(__VA_ARGS__)>(GetProcAddress(GetModuleHandleW(nullptr), #name))
API(napi_status, napi_create_function, napi_env, const char*, size_t, napi_callback, void*, napi_value*);
API(napi_status, napi_set_named_property, napi_env, napi_value, const char*, napi_value);
API(napi_status, napi_get_cb_info, napi_env, napi_callback_info, size_t*, napi_value*, napi_value*, void**);
API(napi_status, napi_get_array_length, napi_env, napi_value, uint32_t*);
API(napi_status, napi_get_element, napi_env, napi_value, uint32_t, napi_value*);
API(napi_status, napi_get_value_string_utf8, napi_env, napi_value, char*, size_t, size_t*);
API(napi_status, napi_create_string_utf8, napi_env, const char*, size_t, napi_value*);
API(napi_status, napi_create_promise, napi_env, napi_deferred*, napi_value*);
API(napi_status, napi_resolve_deferred, napi_env, napi_deferred, napi_value);
API(napi_status, napi_create_async_work, napi_env, napi_value, napi_value, napi_execute, napi_complete, void*, napi_async_work*);
API(napi_status, napi_queue_async_work, napi_env, napi_async_work);
API(napi_status, napi_delete_async_work, napi_env, napi_async_work);

static std::string statusError(KeyCredentialStatus s) {
  switch (s) {
    case KeyCredentialStatus::UserCanceled:
    case KeyCredentialStatus::UserPrefersPassword: return "error cancelled";
    case KeyCredentialStatus::NotFound: return "error changed";
    case KeyCredentialStatus::SecurityDeviceLocked: return "error busy";
    default: return "error unavailable";
  }
}

// The Hello window belongs to Windows and can open behind the app: bring it forward once.
template <typename T> static auto inFront(T operation) {
  for (int i = 0; i < 60 && operation.Status() == AsyncStatus::Started; i++) {
    if (HWND dialog = FindWindowW(L"Credential Dialog Xaml Host", nullptr)) { SetForegroundWindow(dialog); break; }
    Sleep(100);
  }
  return operation.get();
}

static bool goodName(const std::string& n) {
  if (n.size() != 42 || n.rfind("VaultSafe-", 0) != 0) return false;
  return n.find_first_not_of("0123456789abcdef", 10) == std::string::npos;
}

static std::string perform(const std::vector<std::string>& a) {
  const std::string command = a.empty() ? "" : a[0];
  if (command == "check") return KeyCredentialManager::IsSupportedAsync().get() ? "ok" : "error unavailable";
  if (a.size() < 2 || !goodName(a[1])) return "error unavailable";
  const hstring name = to_hstring(a[1]);
  if (command == "create") {
    auto r = inFront(KeyCredentialManager::RequestCreateAsync(name, KeyCredentialCreationOption::ReplaceExisting));
    if (r.Status() != KeyCredentialStatus::Success) return statusError(r.Status());
    auto key = r.Credential().RetrievePublicKey(Core::CryptographicPublicKeyBlobType::X509SubjectPublicKeyInfo);
    return "ok " + to_string(CryptographicBuffer::EncodeToBase64String(key));
  }
  if (command == "sign" && a.size() > 2) {
    auto r = KeyCredentialManager::OpenAsync(name).get();
    if (r.Status() != KeyCredentialStatus::Success) return statusError(r.Status());
    auto s = inFront(r.Credential().RequestSignAsync(CryptographicBuffer::DecodeFromBase64String(to_hstring(a[2]))));
    if (s.Status() != KeyCredentialStatus::Success) return statusError(s.Status());
    return "ok " + to_string(CryptographicBuffer::EncodeToBase64String(s.Result()));
  }
  if (command == "delete") { KeyCredentialManager::DeleteAsync(name).get(); return "ok"; }
  return "error unavailable";
}

struct Job { std::vector<std::string> args; std::string answer; napi_deferred deferred; napi_async_work work; };

// on a thread of the pool: the window of the app never freezes while Windows Hello waits
static void execute(napi_env, void* data) {
  Job* job = static_cast<Job*>(data);
  try { init_apartment(apartment_type::multi_threaded); } catch (...) {}
  try { job->answer = perform(job->args); } catch (...) { job->answer = "error unavailable"; }
}

static void complete(napi_env env, napi_status, void* data) {
  Job* job = static_cast<Job*>(data); napi_value text;
  napi_create_string_utf8(env, job->answer.c_str(), job->answer.size(), &text);
  napi_resolve_deferred(env, job->deferred, text);
  napi_delete_async_work(env, job->work);
  SecureZeroMemory(job->answer.data(), job->answer.size());
  delete job;
}

static napi_value run(napi_env env, napi_callback_info info) {
  size_t argc = 1; napi_value list = nullptr, promise, label; napi_get_cb_info(env, info, &argc, &list, nullptr, nullptr);
  Job* job = new Job(); uint32_t n = 0;
  if (argc == 1 && napi_get_array_length(env, list, &n) == 0 && n <= 4) {
    for (uint32_t i = 0; i < n; i++) {
      napi_value item; char text[4096]; size_t len = 0;
      if (napi_get_element(env, list, i, &item) != 0 || napi_get_value_string_utf8(env, item, text, sizeof text, &len) != 0) { job->args.clear(); break; }
      job->args.emplace_back(text, len);
    }
  }
  napi_create_promise(env, &job->deferred, &promise);
  napi_create_string_utf8(env, "vault-safe-hello", 16, &label);
  napi_create_async_work(env, nullptr, label, execute, complete, job, &job->work);
  napi_queue_async_work(env, job->work);
  return promise;
}

extern "C" __declspec(dllexport) int32_t node_api_module_get_api_version_v1() { return 8; }
extern "C" __declspec(dllexport) napi_value napi_register_module_v1(napi_env env, napi_value exports) {
  napi_value fn; napi_create_function(env, "run", 3, run, nullptr, &fn);
  napi_set_named_property(env, exports, "run", fn);
  return exports;
}
