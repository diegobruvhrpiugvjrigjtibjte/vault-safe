// Touch ID for Vault Safe. Used by src/main/biometrics.mjs, one command per run, one line of answer:
//   check                        -> ok
//   create                       -> ok <key sealed by the Secure Enclave, base64> <throwaway public key, base64>
//   open <key> <public> <reason> -> ok <32-byte shared secret, base64>
// Errors: "error cancelled | changed | busy | unavailable".
// The private key never leaves the Secure Enclave. ".biometryCurrentSet": adding or removing a fingerprint makes it useless.
import CryptoKit
import Foundation
import LocalAuthentication

func finish(_ line: String) -> Never {
    print(line)
    exit(line.hasPrefix("ok") ? 0 : 1)
}

let args = CommandLine.arguments
let command = args.count > 1 ? args[1] : ""
let context = LAContext()
var problem: NSError?
let ready = SecureEnclave.isAvailable && context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &problem)

func code(_ error: Error) -> String {
    let e = error as NSError
    if e.domain == LAError.errorDomain {
        switch LAError.Code(rawValue: e.code) {
        case .userCancel, .appCancel, .systemCancel, .userFallback, .authenticationFailed: return "cancelled"
        case .biometryLockout: return "busy"
        default: return "unavailable"
        }
    }
    return "changed" // the Secure Enclave no longer accepts the key: the fingerprints changed
}

switch command {
case "check":
    finish(ready ? "ok" : "error unavailable")
case "create":
    if !ready { finish(problem?.code == LAError.biometryLockout.rawValue ? "error busy" : "error unavailable") }
    do {
        var failure: Unmanaged<CFError>?
        guard let access = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, [.privateKeyUsage, .biometryCurrentSet], &failure) else { finish("error unavailable") }
        let key = try SecureEnclave.P256.KeyAgreement.PrivateKey(accessControl: access)
        // the private half of the other key is forgotten at once: only the Secure Enclave can compute the secret again
        let peer = P256.KeyAgreement.PrivateKey().publicKey
        finish("ok \(key.dataRepresentation.base64EncodedString()) \(peer.x963Representation.base64EncodedString())")
    } catch { finish("error unavailable") }
case "open":
    guard args.count > 4, let sealed = Data(base64Encoded: args[2]), let other = Data(base64Encoded: args[3]) else { finish("error unavailable") }
    if !ready { finish(problem?.code == LAError.biometryLockout.rawValue ? "error busy" : "error unavailable") }
    context.localizedReason = args[4]
    context.localizedFallbackTitle = ""
    context.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, localizedReason: args[4]) { ok, error in
        if !ok { finish("error \(error.map(code) ?? "cancelled")") }
        do {
            // the same context: the check just made is the one the Secure Enclave asks for
            let key = try SecureEnclave.P256.KeyAgreement.PrivateKey(dataRepresentation: sealed, authenticationContext: context)
            let secret = try key.sharedSecretFromKeyAgreement(with: P256.KeyAgreement.PublicKey(x963Representation: other))
            finish("ok \(secret.withUnsafeBytes { Data($0) }.base64EncodedString())")
        } catch { finish("error \(code(error))") }
    }
    RunLoop.main.run()
default:
    finish("error unavailable")
}
