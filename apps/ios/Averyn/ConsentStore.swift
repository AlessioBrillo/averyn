import Foundation
@preconcurrency import Shared

extension Notification.Name {
    static let consentsChanged = Notification.Name("dev.averyn.consentsChanged")
}

/// `PhoneConsents` on the disk of the phone. They survive a sign-out: what the phone records is its owner's choice.
enum ConsentStore {
    private static var defaults: UserDefaults { .standard }

    private static func set(_ key: String) -> Set<String> { Set(defaults.stringArray(forKey: key) ?? []) }

    static func read() -> PhoneConsents {
        PhoneConsents(
            granted: set("consents.granted"), confirmed: set("consents.confirmed"),
            toRevoke: set("consents.toRevoke"), account: defaults.string(forKey: "consents.account")
        )
    }

    static func write(_ consents: PhoneConsents) {
        defaults.set(Array(consents.granted), forKey: "consents.granted")
        defaults.set(Array(consents.confirmed), forKey: "consents.confirmed")
        defaults.set(Array(consents.toRevoke), forKey: "consents.toRevoke")
        defaults.set(consents.account, forKey: "consents.account")
    }

    static var pendingMask: PendingMask? {
        get {
            defaults.string(forKey: "consents.maskActivity").map {
                PendingMask(activityId: $0, scopes: set("consents.maskScopes"))
            }
        }
        set {
            defaults.set(newValue?.activityId, forKey: "consents.maskActivity")
            defaults.set(newValue.map { Array($0.scopes) }, forKey: "consents.maskScopes")
        }
    }
}
