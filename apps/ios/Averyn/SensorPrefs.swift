import Foundation

/// The one sensor the person chose. The identifier is the one iOS gives a peripheral on this phone.
struct ChosenSensor: Equatable {
    let identifier: UUID
    let name: String?
    let isBand: Bool
}

/// The choices about sensors, kept on this phone only (settings, not health data).
enum SensorPrefs {
    private static var defaults: UserDefaults { .standard }

    static var chosen: ChosenSensor? {
        get {
            guard let id = defaults.string(forKey: "sensor.identifier").flatMap({ UUID(uuidString: $0) }) else {
                return nil
            }
            return ChosenSensor(
                identifier: id, name: defaults.string(forKey: "sensor.name"),
                isBand: defaults.bool(forKey: "sensor.isBand")
            )
        }
        set {
            for key in ["sensor.maker", "sensor.model", "sensor.firmware"] { defaults.removeObject(forKey: key) }
            defaults.set(newValue?.identifier.uuidString, forKey: "sensor.identifier")
            defaults.set(newValue?.name, forKey: "sensor.name")
            defaults.set(newValue?.isBand ?? false, forKey: "sensor.isBand")
        }
    }

    /// What the chosen sensor says of itself (Device Information), once a connection has read it. No serial number.
    static var maker: String? {
        get { defaults.string(forKey: "sensor.maker") }
        set { defaults.set(newValue, forKey: "sensor.maker") }
    }
    static var model: String? {
        get { defaults.string(forKey: "sensor.model") }
        set { defaults.set(newValue, forKey: "sensor.model") }
    }
    static var firmware: String? {
        get { defaults.string(forKey: "sensor.firmware") }
        set { defaults.set(newValue, forKey: "sensor.firmware") }
    }

    /// The raw signals of a band may go up over mobile data; without it they wait for an unmetered network.
    static var rawOnMobile: Bool {
        get { defaults.bool(forKey: "sensor.rawOnMobile") }
        set { defaults.set(newValue, forKey: "sensor.rawOnMobile") }
    }
}
