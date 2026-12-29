@preconcurrency import AppAuth
import Foundation
import Shared
import UIKit

enum AuthError: Error {
    case noServer
    case badServerResponse
    case cancelled
    case noToken
}

/// The server this app syncs to, and the OIDC session with that server's identity provider (ADR-0011): the app
/// is given only the server URL; the issuer and client id come from `GET /v1/client-config`. Authorization code
/// with PKCE in the system browser (AppAuth, RFC 8252); the session lives in the Keychain (`KeychainStore`).
@MainActor
final class AuthManager: ObservableObject {
    /// Must match the redirect URI registered with the identity provider (infrastructure/compose/idp-init.sh).
    private static let redirectURL = URL(string: "dev.averyn.app:/oauth2redirect")!
    private static let serverKey = "serverURL"
    private static let apiVersionKey = "serverApiVersion"
    private static let minClientVersionKey = "serverMinClientVersion"
    private static let mapStyleUrlKey = "serverMapStyleUrl"
    private static let privacyUrlKey = "serverPrivacyPolicyUrl"
    private static let termsUrlKey = "serverTermsUrl"

    /// The server of this app. Set only when the user commits it (the field keeps its own buffer): another server
    /// is another account, so a session of the old one ends here, and its token is never sent to the new address.
    @Published var serverURL: String {
        didSet {
            if isSignedIn, Self.normalized(oldValue) != Self.normalized(serverURL) { signOut() }
            UserDefaults.standard.set(serverURL, forKey: Self.serverKey)
        }
    }

    private static func normalized(_ raw: String) -> String {
        var url = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while url.hasSuffix("/") { url.removeLast() }
        return url
    }

    @Published private(set) var isSignedIn: Bool

    private var authState: OIDAuthState?
    private var flow: OIDExternalUserAgentSession?

    init() {
        serverURL = UserDefaults.standard.string(forKey: Self.serverKey) ?? ""
        let state = KeychainStore.loadAuthState()
        authState = state
        isSignedIn = state?.isAuthorized ?? false
    }

    /// The server URL as typed, trimmed and without trailing slashes; nil if empty.
    var normalizedServerURL: String? {
        let url = Self.normalized(serverURL)
        return url.isEmpty ? nil : url
    }

    /// Reads the configuration of the server again (TDD-0011).
    ///
    /// The versions it carries say whether this app and this server still fit together: the app warns, it
    /// never refuses to work. A failure is not fatal: the last known answer is kept.
    func refreshServerConfig() async {
        guard let server = normalizedServerURL else { return }
        guard let config = try? await fetchClientConfig(server: server) else { return }
        rememberServerConfig(config)
    }

    /// How this app and the server fit together (TDD-0011).
    var compatibility: ClientCompatibility {
        let stored = Int32(UserDefaults.standard.integer(forKey: Self.apiVersionKey))
        return Api.shared.checkCompatibility(
            serverApiVersion: stored == 0 ? Api.shared.API_VERSION : stored,
            supportedApiVersion: Api.shared.SUPPORTED_API_VERSION,
            minClientVersion: UserDefaults.standard.string(forKey: Self.minClientVersionKey),
            clientVersion: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String
        )
    }

    /// The style of the map the server advertises (`mapStyleUrl`), as of the last configuration that was read; nil
    /// before the app ever reached the server. Whoever serves the style sees the area the user looks at.
    var mapStyleURL: URL? {
        UserDefaults.standard.string(forKey: Self.mapStyleUrlKey).flatMap(URL.init(string:))
    }

    /// The operator's privacy notice and terms, as of the last configuration; nil when it has none. Only http(s)
    /// links are ever kept: the app opens them.
    var privacyPolicyURL: URL? { storedLink(Self.privacyUrlKey) }
    var termsURL: URL? { storedLink(Self.termsUrlKey) }

    private func storedLink(_ key: String) -> URL? {
        guard let text = UserDefaults.standard.string(forKey: key), let url = URL(string: text),
              url.scheme == "https" || url.scheme == "http", url.host != nil else { return nil }
        return url
    }

    private func rememberServerConfig(_ config: ClientConfig) {
        UserDefaults.standard.set(config.privacyPolicyUrl, forKey: Self.privacyUrlKey)
        UserDefaults.standard.set(config.termsUrl, forKey: Self.termsUrlKey)
        UserDefaults.standard.set(config.apiVersion ?? Api.shared.API_VERSION, forKey: Self.apiVersionKey)
        UserDefaults.standard.set(config.minClientVersion, forKey: Self.minClientVersionKey)
        let style = config.mapStyleUrl?.trimmingCharacters(in: .whitespaces)
        UserDefaults.standard.set(style?.isEmpty == false ? style : nil, forKey: Self.mapStyleUrlKey)
    }

    /// Opens the system browser at the IdP's login page and stores the session. Throws if the server cannot be
    /// reached or the user cancels.
    func signIn() async throws {
        guard let server = normalizedServerURL else { throw AuthError.noServer }
        let config = try await fetchClientConfig(server: server)
        rememberServerConfig(config)
        let issuer = config.issuer.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let discoveryURL = URL(string: issuer + "/.well-known/openid-configuration") else {
            throw AuthError.badServerResponse
        }
        let configuration = try await discover(discoveryURL)
        let request = OIDAuthorizationRequest(
            configuration: configuration,
            clientId: config.clientId,
            // offline_access: a refresh token, so background sync keeps working
            scopes: ["openid", "offline_access"],
            redirectURL: Self.redirectURL,
            responseType: OIDResponseTypeCode,
            additionalParameters: nil
        )
        guard let presenter = Self.topViewController() else { throw AuthError.cancelled }
        let state: OIDAuthState = try await withCheckedThrowingContinuation { continuation in
            flow = OIDAuthState.authState(byPresenting: request, presenting: presenter) { state, error in
                if let state {
                    continuation.resume(returning: state)
                } else {
                    continuation.resume(throwing: error ?? AuthError.cancelled)
                }
            }
        }
        flow = nil
        save(state)
    }

    /// An access token that is valid now (refreshing it if needed), or nil if the user is not signed in or the IdP
    /// refused the refresh token (then the session is dropped: sign in again). Throws on transient trouble such as
    /// no network: the caller retries later.
    /// Which account of which server is signed in, only to be compared; nil when none is, or when the identity
    /// provider does not say who it is.
    var accountKey: String? {
        guard isSignedIn, let token = authState?.lastTokenResponse?.idToken,
              let subject = OIDIDToken(idTokenString: token)?.subject else { return nil }
        return "\(serverURL)|\(subject)"
    }

    func freshAccessToken() async throws -> String? {
        guard let state = authState else { return nil }
        do {
            let token: String = try await withCheckedThrowingContinuation { continuation in
                state.performAction(freshTokens: { accessToken, _, error in
                    if let accessToken {
                        continuation.resume(returning: accessToken)
                    } else {
                        continuation.resume(throwing: error ?? AuthError.noToken)
                    }
                })
            }
            save(state) // a refresh changes the stored tokens
            return token
        } catch let error as NSError where error.domain == OIDOAuthTokenErrorDomain {
            signOut()
            return nil
        }
    }

    /// Forgets the session on this device. (The IdP session in the browser is not ended: add end_session later.)
    func signOut() {
        authState = nil
        isSignedIn = false
        KeychainStore.deleteAuthState()
        // The copy of the server belongs to the session (TDD-0011).
        AppModel.shared.clearServerCache()
    }

    private func save(_ state: OIDAuthState) {
        authState = state
        isSignedIn = state.isAuthorized
        KeychainStore.saveAuthState(state)
    }

    /// The configuration of the server: the sign-in part and the versions (TDD-0011).
    private struct ClientConfig: Decodable {
        let issuer: String
        let clientId: String
        /// Absent on an older server: the app then assumes the version it knows.
        let apiVersion: Int?
        let minClientVersion: String?
        let mapStyleUrl: String?
        let privacyPolicyUrl: String?
        let termsUrl: String?
    }

    /// `GET /v1/client-config` (public): the issuer and the public client id apps sign in with.
    private func fetchClientConfig(server: String) async throws -> ClientConfig {
        guard let url = URL(string: server + "/v1/client-config") else { throw AuthError.noServer }
        let (data, response) = try await URLSession.shared.data(from: url)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw AuthError.badServerResponse }
        return try JSONDecoder().decode(ClientConfig.self, from: data)
    }

    private func discover(_ url: URL) async throws -> OIDServiceConfiguration {
        try await withCheckedThrowingContinuation { continuation in
            OIDAuthorizationService.discoverConfiguration(forDiscoveryURL: url) { configuration, error in
                if let configuration {
                    continuation.resume(returning: configuration)
                } else {
                    continuation.resume(throwing: error ?? AuthError.badServerResponse)
                }
            }
        }
    }

    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}
