package app.companion

import app.companion.transport.NetFail

/** The connection stages shown as a checklist (see ui/Checklist.kt). Order = the order they must succeed. */
enum class Stage { Bluetooth, Permission, Network, Computer, SecureLink, SoundDeck }
enum class StageStatus { Ok, Now, Bad, Dim }
enum class Fix { TurnOnBluetooth, GrantPermission, Retry, PairAgain }
data class StageRow(val stage: Stage, val status: StageStatus, val reason: String? = null, val fix: Fix? = null, val detail: String? = null)

/**
 * Pure mapping from what the phone knows to the checklist rows (unit-tested). Rows follow the path shown:
 * Bluetooth path = Bluetooth, Permission, Computer, SecureLink, SoundDeck; Wi-Fi path = Network instead of the first two.
 * System checks win over link state: if Bluetooth is off or not allowed, nothing below them can be true.
 * [btRequired] is false when the link goes over USB/TCP, which makes the first two stages pass.
 */
fun buildChecklist(pc: String, btRequired: Boolean, btEnabled: Boolean, permGranted: Boolean, link: LinkState, sdStatus: String?): List<StageRow> {
    var at = Stage.entries.size // index of the first non-passing stage; size = all passed
    var status = StageStatus.Ok
    var reason: String? = null; var fix: Fix? = null; var detail: String? = null
    fun stop(s: Stage, st: StageStatus, r: String? = null, f: Fix? = null, d: String? = null) { at = s.ordinal; status = st; reason = r; fix = f; detail = d }
    // One path at a time, so the list fits a landscape screen: Wi-Fi rows replace the two Bluetooth rows.
    val wifi = link is LinkState.Connecting && link.via == "wifi" || link is LinkState.Connected && link.via == "wifi" || link is LinkState.Failed && link.wifi != null
    val bt = btRequired && !wifi // on the Wi-Fi path Bluetooth is only the fallback: its rows are hidden, so it must not hide the Wi-Fi failure
    when {
        bt && !btEnabled -> stop(Stage.Bluetooth, StageStatus.Bad, "Bluetooth is off", Fix.TurnOnBluetooth)
        bt && !permGranted -> stop(Stage.Permission, StageStatus.Bad, "Nearby devices not allowed", Fix.GrantPermission)
        link is LinkState.Connecting -> stop(link.stage, StageStatus.Now)
        link is LinkState.Failed -> when (link.stage) {
            Stage.SecureLink -> if (link.repair) stop(Stage.SecureLink, StageStatus.Bad, "Pairing no longer valid", Fix.PairAgain, link.detail)
                else stop(Stage.SecureLink, StageStatus.Bad, "Secure link failed", Fix.Retry, link.detail)
            Stage.Network -> stop(Stage.Network, StageStatus.Bad, if (link.wifi == NetFail.Kind.NotOnNetwork) "Not on Wi-Fi" else "$pc not on this Wi-Fi", Fix.Retry, link.detail)
            else -> stop(Stage.Computer, StageStatus.Bad, when (link.wifi) {
                NetFail.Kind.Refused -> "Blocked by $pc's firewall"
                NetFail.Kind.NoAnswer -> "$pc not answering on Wi-Fi"
                else -> "$pc not found"
            }, Fix.Retry, link.detail)
        }
        link is LinkState.Connected -> when (sdStatus) {
            "disabled" -> stop(Stage.SoundDeck, StageStatus.Bad, "Turn on External control", Fix.Retry)
            "not-running" -> stop(Stage.SoundDeck, StageStatus.Bad, "SoundDeck isn't running", Fix.Retry)
        }
        else -> stop(Stage.Computer, StageStatus.Now)
    }
    return Stage.entries.filter { if (wifi) it != Stage.Bluetooth && it != Stage.Permission else it != Stage.Network }.map { s ->
        when {
            s.ordinal < at -> StageRow(s, StageStatus.Ok)
            s.ordinal == at -> StageRow(s, status, reason, fix, detail)
            else -> StageRow(s, StageStatus.Dim)
        }
    }
}
