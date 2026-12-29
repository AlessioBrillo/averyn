@preconcurrency import Shared
import SwiftUI

/// The profile, the backup of everything on the phone, and, closed, what needs a server.
struct SettingsScreen: View {
    @ObservedObject var viewModel: RecorderViewModel
    @ObservedObject private var auth = AppModel.shared.auth
    @State private var advanced = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    ProfileSection(viewModel: viewModel, isSignedIn: auth.isSignedIn)
                    BandSection()
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Backup").font(.headline)
                        Text("The files are only on this phone: deleting the app deletes them.")
                        Button("Export everything (ZIP)") { viewModel.exportEverything() }
                        if let message = viewModel.exportAllMessage { Text(message) }
                        if let url = viewModel.exportAllURL {
                            ShareLink(item: url) { Text("Share the ZIP") }
                        }
                    }
                    DisclosureGroup("Server and account", isExpanded: $advanced) {
                        AccountSection(auth: AppModel.shared.auth, sync: AppModel.shared.sync, viewModel: viewModel)
                    }
                    // The build under test is named in every row of the device matrix: it is read here, not guessed.
                    Text(tr("Averyn %@ (%@)", Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?", Bundle.main.infoDictionary?["AverynCommit"] as? String ?? "dev"))
                        .font(.footnote)
                }
                .padding()
            }
            .navigationTitle("Settings")
        }
    }
}

/// TDD-0002: which server to sync to, sign-in with its identity provider, and where the latest activity stands.
struct AccountSection: View {
    @ObservedObject var auth: AuthManager
    @ObservedObject var sync: SyncService
    @ObservedObject var viewModel: RecorderViewModel
    @Environment(\.scenePhase) private var scenePhase
    @State private var message: String?
    @State private var compatibility: ClientCompatibility = .ok
    @State private var cacheSize: String = ""
    @State private var confirmingDelete = false
    @State private var deleteWord = ""
    /// What the user is typing; it becomes the server of the app only when committed (see `AuthManager.serverURL`).
    @State private var serverField = ""

    var body: some View {
        VStack(spacing: 8) {
            TextField("Server URL", text: $serverField)
                .onSubmit { auth.serverURL = serverField }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .textFieldStyle(.roundedBorder)
            HStack {
                if auth.isSignedIn {
                    Button("Sign out") { auth.signOut() }
                } else {
                    Button("Sign in") {
                        auth.serverURL = serverField
                        Task {
                            do {
                                try await auth.signIn()
                                message = nil
                                await sync.syncNow()
                            } catch {
                                message = tr("Sign-in failed")
                            }
                        }
                    }
                }
                Button("Sync now") {
                    auth.serverURL = serverField
                    Task { await sync.syncNow() }
                }
            }
            if let warning = compatibilityText(compatibility) {
                Text(warning)
            }
            if !cacheSize.isEmpty {
                Text(cacheSize)
                Button("Delete the offline copy") {
                    Task {
                        let repository = AppModel.shared.history()
                        try? await repository.clearCache()
                        cacheSize = await cacheSizeText()
                    }
                }
            }
            if auth.isSignedIn {
                Button("Delete my account", role: .destructive) {
                    deleteWord = ""
                    confirmingDelete = true
                }
            }
            // The operator's own documents (the controller of the data of this instance), when it published them.
            HStack {
                if let url = auth.privacyPolicyURL { Link("Privacy policy", destination: url) }
                if let url = auth.termsURL { Link("Terms of service", destination: url) }
            }
            if let message { Text(message) }
            Text(sync.statusText)
        }
        // The last confirmation (ADR-0017): the user types the word, so a stray tap cannot delete an account.
        .alert("Delete your account?", isPresented: $confirmingDelete) {
            TextField("Type delete to confirm", text: $deleteWord)
            Button("Delete my account", role: .destructive) {
                guard deleteWord.trimmingCharacters(in: .whitespaces).lowercased() == "delete" else { return }
                Task {
                    if await viewModel.deleteAccount() {
                        cacheSize = ""
                        message = tr(
                            "Your account and its data were deleted from the server. The recordings on this device stay. "
                                + "Your sign-in at the identity provider is not removed."
                        )
                    } else {
                        message = tr("Could not delete your account. Try again.")
                    }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "This removes all your activities and their recorded data from the server for good. The recordings on this device stay. Your sign-in at the identity provider is not removed: close it there if you want it gone. Export your data first if you want a copy."
            )
        }
        // Only while the screen is in front: nothing here is worth CPU or battery while a recording runs with the
        // screen locked. The task restarts by itself when the scene becomes active again.
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            await auth.refreshServerConfig()
            compatibility = auth.compatibility
            cacheSize = await cacheSizeText()
            while !Task.isCancelled {
                sync.refreshStatus()
                try? await Task.sleep(for: .seconds(3))
            }
        }
        .onAppear { serverField = auth.serverURL }
    }

    /// What the copy of the server occupies on this device.
    private func cacheSizeText() async -> String {
        let repository = AppModel.shared.history()
        guard let stats = try? await repository.cacheStats(), stats.detailCount > 0 else { return "" }
        return tr("Offline copy: %@ activities, %@ kB", "\(stats.detailCount)", "\(stats.bytes / 1024)")
    }
}

/// The SYNAPSE band (ADR-0030): use it as the sensor of a recording, let its raw signals go up over mobile data, and
/// forget the one found. The consents for what it records are managed with the account. The choices live on this
/// phone only; `SynapseBand` reads the same keys.
struct BandSection: View {
    @AppStorage(BandPrefs.useKey) private var useBand = false
    @AppStorage(BandPrefs.rawOnMobileKey) private var rawOnMobile = false
    @AppStorage(BandPrefs.identifierKey) private var identifier = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("SYNAPSE band")
            Toggle("Record with a SYNAPSE band instead of a heart-rate strap", isOn: $useBand)
            Toggle("Upload its raw signals on mobile data too (large)", isOn: $rawOnMobile)
                .disabled(!useBand)
            if !identifier.isEmpty {
                Button("Forget this band") { identifier = "" }
            }
        }
    }
}

/// The settings (TDD-0012): the unit system and the maximum heart rate. They live on the phone and work with no
/// account; with a session they are kept in step with the server.
struct ProfileSection: View {
    @ObservedObject var viewModel: RecorderViewModel
    let isSignedIn: Bool
    @State private var units: UnitSystem = .metric
    @State private var maxHr = ""
    @State private var loaded = false

    var body: some View {
        let input = UserProfileKt.parseMaxHr(text: maxHr)
        Group {
            VStack(alignment: .leading, spacing: 8) {
                Text("Profile")
                Picker("Units", selection: $units) {
                    Text("Metric (km, m)").tag(UnitSystem.metric)
                    Text("Imperial (mi, ft)").tag(UnitSystem.imperial)
                }
                .pickerStyle(.segmented)
                .disabled(!loaded)
                TextField("Maximum heart rate (bpm)", text: $maxHr)
                    .keyboardType(.numberPad)
                    .textFieldStyle(.roundedBorder)
                    .disabled(!loaded)
                if !input.valid {
                    Text(
                        tr(
                            "A whole number from %@ to %@, or empty.",
                            "\(UserProfile.companion.MIN_MAX_HR_BPM)",
                            "\(UserProfile.companion.MAX_MAX_HR_BPM)"
                        )
                    )
                }
                Button("Save profile") {
                    Task { await viewModel.saveProfile(units: units, maxHr: input) }
                }
                .disabled(!loaded || !input.valid)
                if let message = viewModel.profileMessage { Text(message) }
            }
            .task(id: isSignedIn) {
                await viewModel.loadProfile()
                if let profile = viewModel.profile {
                    units = profile.units
                    maxHr = profile.maxHrBpm.map { String($0.intValue) } ?? ""
                    loaded = true
                }
            }
        }
    }
}
