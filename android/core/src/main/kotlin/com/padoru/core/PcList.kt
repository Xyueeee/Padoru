package com.padoru.core

/**
 * The PCs that the user can choose from, each only once. Wi-Fi and Bluetooth know them by ids of their own, so only their names
 * tell that two are the same.
 */
object PcList {
    /** Windows cuts the name that Padoru.exe goes by to this. */
    private const val MAX_WINDOWS_NAME = 15

    class Entry<out W, out B>(val name: String, val wifi: W?, val bluetooth: B?)

    fun isSame(wifiName: String, bluetoothName: String): Boolean =
        wifiName.isNotEmpty() && (
            wifiName.equals(bluetoothName, ignoreCase = true) ||
                wifiName.length == MAX_WINDOWS_NAME && bluetoothName.startsWith(wifiName, ignoreCase = true)
            )

    /**
     * Whether unpairing a PC over Wi-Fi is also about the one that Bluetooth remembers, as the user means the PC and not one way
     * to it.
     *
     * @param isPicked Whether the unpaired one was the PC that this phone is for.
     * @param bluetoothName Null if it can't be known now, as Bluetooth is off or not allowed.
     */
    fun isUnpairedToo(wifiName: String, isPicked: Boolean, bluetoothName: String?): Boolean =
        if (bluetoothName == null || wifiName.isEmpty()) isPicked else isSame(wifiName, bluetoothName)

    /**
     * Whether Bluetooth is only a guess when the user chooses a PC, so that Automatic leaves it alone until it worked once.
     *
     * @param hasWifi Whether the PC can also be reached over Wi-Fi.
     */
    fun isGuess(mode: Mode, hasWifi: Boolean): Boolean = if (mode == Mode.AUTOMATIC) hasWifi else !mode.isBluetooth

    /**
     * Without the ones that are only remembered while another one with the same name is there, or is the picked one. Padoru on a PC
     * gets a new id when Windows is installed again, and the old one would stay in the list for good.
     */
    fun <W> withoutOld(pcs: List<W>, name: (W) -> String, isThere: (W) -> Boolean, isPicked: (W) -> Boolean): List<W> = pcs.filter { pc ->
        isThere(pc) || pcs.none { it != pc && name(it).equals(name(pc), ignoreCase = true) && (isThere(it) || isPicked(it)) }
    }

    /** PCs with the same name stay apart, as nothing tells which one is which. */
    fun <W, B> merge(wifi: List<Pair<String, W>>, bluetooth: List<Pair<String, B>>): List<Entry<W, B>> {
        val rest = bluetooth.toMutableList()
        val entries = wifi.map { (name, pc) ->
            val twins = wifi.count { it.first.equals(name, ignoreCase = true) }
            val same = rest.filter { isSame(name, it.first) }.singleOrNull()?.takeIf { twins == 1 }
            rest.remove(same)
            Entry(same?.first ?: name, pc, same?.second)
        }
        return (entries + rest.map { Entry(it.first, null, it.second) }).sortedBy { it.name.lowercase() }
    }

    /**
     * The one PC that this phone listens to, by id. Others may be there too, for example on the other end of the cable while the
     * user chose Wi-Fi, and must not change anything.
     */
    fun inCharge(mode: Mode, onCable: String?, picked: String?): String? =
        if (mode <= Mode.TETHERING) onCable ?: picked else picked ?: onCable
}
