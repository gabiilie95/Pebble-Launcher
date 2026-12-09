package com.ilieinc.harborlauncher.sync.core

/**
 * Matches system apps between phones of different brands in a sync group.
 *
 * A layout made on a Pixel holds Pixel Camera, Google's Phone app and so on. On a Samsung phone those
 * apps do not exist, so they used to become placeholders. Instead:
 *
 * - When a device exports its layout, each app that fills a system role on that device (its camera,
 *   its default phone app, ...) is tagged with the role ([tag]). The tags travel inside the layout.
 * - When a device applies a layout, a tagged app that is missing there is swapped for the app that
 *   fills the same role on this device ([plan]). Layouts written before tags existed fall back to a
 *   short list of well known system packages ([knownRole]).
 * - Any other missing app stays a placeholder. Tapping it lets the person pick an app on this device;
 *   that choice is a per-device [plan] rule and is never pushed to other devices.
 *
 * A swapped item remembers the app it replaced, and the exporting device writes that original back
 * into the layout it sends, so other devices always see the layout as it was made.
 */
object SystemAppRoles {

    /** The system roles Harbor can match. The order is the priority when one app fills several roles. */
    enum class Role(val key: String) {
        CAMERA("camera"),
        PHONE("phone"),
        MESSAGES("messages"),
        CONTACTS("contacts"),
        BROWSER("browser"),
        GALLERY("gallery"),
        CLOCK("clock"),
        CALCULATOR("calculator"),
        CALENDAR("calendar"),
        EMAIL("email"),
        FILES("files"),
        MUSIC("music"),
        MAPS("maps"),
        ;

        companion object {
            fun fromKey(key: String?): Role? = entries.firstOrNull { it.key == key }
        }
    }

    /** An app's launcher entry: package and activity class. */
    data class Component(val pkg: String, val cls: String) {
        fun flatten(): String = "$pkg/$cls"

        companion object {
            /** Parses `package/class`, also the short form `package/.Class`. */
            fun unflatten(value: String?): Component? {
                if (value == null) return null
                val slash = value.indexOf('/')
                if (slash <= 0 || slash == value.length - 1) return null
                val pkg = value.substring(0, slash)
                val cls = value.substring(slash + 1).let { if (it.startsWith(".")) pkg + it else it }
                return Component(pkg, cls)
            }
        }
    }

    /** An app item of the layout being applied. */
    data class Row(val id: Long, val component: Component)

    /** Replace the app of row [itemId] with [replacement]. [role] is null for a choice the person made. */
    data class Swap(val itemId: Long, val replacement: Component, val role: Role?)

    /**
     * System apps of the common brands, for layouts that carry no role tags (written before this
     * existed, or by a device that could not tell its role apps). Only apps that differ per brand.
     */
    private val KNOWN_PACKAGES: Map<String, Role> = mapOf(
        // Camera
        "com.google.android.GoogleCamera" to Role.CAMERA,
        "com.sec.android.app.camera" to Role.CAMERA,
        "com.android.camera" to Role.CAMERA,
        "com.android.camera2" to Role.CAMERA,
        "com.oneplus.camera" to Role.CAMERA,
        "com.oplus.camera" to Role.CAMERA,
        "com.motorola.camera3" to Role.CAMERA,
        "com.motorola.camera2" to Role.CAMERA,
        "com.huawei.camera" to Role.CAMERA,
        "com.sonyericsson.android.camera" to Role.CAMERA,
        "com.asus.camera" to Role.CAMERA,
        "org.codeaurora.snapcam" to Role.CAMERA,
        // Phone
        "com.google.android.dialer" to Role.PHONE,
        "com.samsung.android.dialer" to Role.PHONE,
        "com.android.dialer" to Role.PHONE,
        // Messages
        "com.google.android.apps.messaging" to Role.MESSAGES,
        "com.samsung.android.messaging" to Role.MESSAGES,
        "com.android.mms" to Role.MESSAGES,
        "com.android.messaging" to Role.MESSAGES,
        // Contacts
        "com.google.android.contacts" to Role.CONTACTS,
        "com.samsung.android.app.contacts" to Role.CONTACTS,
        "com.android.contacts" to Role.CONTACTS,
        // Browser
        "com.sec.android.app.sbrowser" to Role.BROWSER,
        "com.android.browser" to Role.BROWSER,
        "com.heytap.browser" to Role.BROWSER,
        "com.mi.globalbrowser" to Role.BROWSER,
        // Gallery
        "com.sec.android.gallery3d" to Role.GALLERY,
        "com.android.gallery3d" to Role.GALLERY,
        "com.miui.gallery" to Role.GALLERY,
        "com.oneplus.gallery" to Role.GALLERY,
        "com.coloros.gallery3d" to Role.GALLERY,
        "com.motorola.gallery" to Role.GALLERY,
        // Clock
        "com.google.android.deskclock" to Role.CLOCK,
        "com.sec.android.app.clockpackage" to Role.CLOCK,
        "com.android.deskclock" to Role.CLOCK,
        "com.oneplus.deskclock" to Role.CLOCK,
        "com.coloros.alarmclock" to Role.CLOCK,
        // Calculator
        "com.google.android.calculator" to Role.CALCULATOR,
        "com.sec.android.app.popupcalculator" to Role.CALCULATOR,
        "com.android.calculator2" to Role.CALCULATOR,
        "com.miui.calculator" to Role.CALCULATOR,
        "com.oneplus.calculator" to Role.CALCULATOR,
        "com.coloros.calculator" to Role.CALCULATOR,
        // Calendar
        "com.google.android.calendar" to Role.CALENDAR,
        "com.samsung.android.calendar" to Role.CALENDAR,
        "com.android.calendar" to Role.CALENDAR,
        // Email
        "com.samsung.android.email.provider" to Role.EMAIL,
        "com.android.email" to Role.EMAIL,
        // Files
        "com.google.android.apps.nbu.files" to Role.FILES,
        "com.google.android.documentsui" to Role.FILES,
        "com.android.documentsui" to Role.FILES,
        "com.sec.android.app.myfiles" to Role.FILES,
        "com.mi.android.globalFileexplorer" to Role.FILES,
        // Music
        "com.sec.android.app.music" to Role.MUSIC,
        "com.android.music" to Role.MUSIC,
    )

    /** The role of a well known system [pkg], if it is one. */
    fun knownRole(pkg: String): Role? = KNOWN_PACKAGES[pkg]

    /**
     * The role tags to save in a layout being exported.
     *
     * [layout] is every app component in the layout. [holders] is, for each role, the app that fills it
     * on this device. [saved] is the tags the layout already carried (from the device that made it).
     * A component is tagged when it is a role's app here, or belongs to that app's package (unless two
     * roles share the package, as on phones where Phone and Contacts are one app). Saved tags are kept
     * for components still in the layout. Keys are flattened components.
     */
    fun tag(layout: Collection<Component>, holders: Map<Role, Component>, saved: Map<String, Role>): Map<String, Role> {
        val present = layout.toSet()
        val out = LinkedHashMap<String, Role>()
        // Exact matches first, in role order.
        for (role in Role.entries) {
            val holder = holders[role] ?: continue
            if (holder in present) out.putIfAbsent(holder.flatten(), role)
        }
        // Other entries of a role's package, when only one role uses that package.
        val rolesPerPackage = holders.values.groupingBy { it.pkg }.eachCount()
        for (role in Role.entries) {
            val holder = holders[role] ?: continue
            if (rolesPerPackage[holder.pkg] != 1) continue
            present.filter { it.pkg == holder.pkg }.forEach { out.putIfAbsent(it.flatten(), role) }
        }
        val presentKeys = present.mapTo(HashSet()) { it.flatten() }
        saved.forEach { (key, role) -> if (key in presentKeys) out.putIfAbsent(key, role) }
        return out
    }

    /**
     * The swaps for a layout being applied on this device.
     *
     * - [rows]: the layout's app items in this device's main profile.
     * - [tags]: the role tags the layout carries.
     * - [isInstalled]: whether a package has a launcher entry on this device.
     * - [rules]: the person's own choices on this device, missing package to replacement.
     * - [resolve]: the app that fills a role on this device, if any.
     *
     * Installed apps are never touched. A rule wins over a role. Anything else that is missing is
     * left alone and stays a placeholder.
     */
    fun plan(
        rows: List<Row>,
        tags: Map<String, Role>,
        isInstalled: (String) -> Boolean,
        rules: Map<String, Component>,
        resolve: (Role) -> Component?,
    ): List<Swap> {
        val installed = HashMap<String, Boolean>()
        fun installed(pkg: String) = installed.getOrPut(pkg) { isInstalled(pkg) }
        val resolved = HashMap<Role, Component?>()
        val swaps = mutableListOf<Swap>()
        for (row in rows) {
            val pkg = row.component.pkg
            if (installed(pkg)) continue
            val rule = rules[pkg]
            if (rule != null && rule.pkg != pkg && installed(rule.pkg)) {
                swaps += Swap(row.id, rule, null)
                continue
            }
            val role = tags[row.component.flatten()] ?: knownRole(pkg) ?: continue
            val replacement = resolved.getOrPut(role) { resolve(role) } ?: continue
            if (replacement.pkg == pkg) continue
            swaps += Swap(row.id, replacement, role)
        }
        return swaps
    }
}
