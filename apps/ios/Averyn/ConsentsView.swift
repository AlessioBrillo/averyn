@preconcurrency import Shared
import SwiftUI

/// The scopes a person can allow on this phone, in the order of the page. The stress class is not one (ADR-0042).
private let phoneScopes = ["signal_quality", "rr_recording", "hrv_analysis", "raw_signals"]

/// Health data from sensors (ADR-0043): each kind is allowed by itself, on this phone and with no account.
/// Withdrawing deletes, so it is asked twice.
struct ConsentsView: View {
    @State private var granted = AppModel.shared.consents.granted
    @State private var withdrawing: String?

    var body: some View {
        List {
            Text(
                "A strap or a band can measure more than the heart rate. It is health data, so nothing below is recorded unless you allow it, one kind at a time. It stays on this phone, with or without an account."
            )
            ForEach(phoneScopes, id: \.self) { scope in
                Toggle(isOn: binding(scope)) {
                    VStack(alignment: .leading) {
                        Text(name(scope))
                        Text(explanation(scope)).font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle("Health data")
        .onReceive(NotificationCenter.default.publisher(for: .consentsChanged)) { _ in
            granted = AppModel.shared.consents.granted
        }
        .alert(
            "Stop recording and delete?",
            isPresented: Binding(get: { withdrawing != nil }, set: { if !$0 { withdrawing = nil } }),
            presenting: withdrawing
        ) { scope in
            Button("Stop and delete", role: .destructive) { AppModel.shared.setConsent(scope, false) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text(
                "What was already recorded of this kind is deleted from this phone and, if you have one, from your account. Your activities stay."
            )
        }
    }

    private func binding(_ scope: String) -> Binding<Bool> {
        Binding(
            get: { granted.contains(scope) },
            set: { on in
                if on { AppModel.shared.setConsent(scope, true) } else { withdrawing = scope }
            }
        )
    }

    private func name(_ scope: String) -> String {
        switch scope {
        case "signal_quality": return tr("Signal quality")
        case "rr_recording": return tr("Intervals between heartbeats")
        case "hrv_analysis": return tr("Heart rate variability")
        default: return tr("Raw signals of the band")
        }
    }

    private func explanation(_ scope: String) -> String {
        switch scope {
        case "signal_quality": return tr("How good the band's signal is, how much you move, and its battery.")
        case "rr_recording": return tr("The time between one beat and the next, from a strap or a band.")
        case "hrv_analysis": return tr("How much the time between beats varies. Not a diagnosis.")
        default:
            return tr(
                "The band's electrical and optical heart signals and its motion. The most personal data a band has, and large files. Not a medical recording."
            )
        }
    }
}
