package io.github.crossbowcraft13.openvoice.agent

/** Decides which taps the user has to agree to while the agent is set to ask first. */
object Caution {
    // Matched against the button and against the agent's own description, so neither alone can hide a step.
    private val important = Regex(
        "\\b(?:send|sending|sends|pay|pays|paying|payment|buy|buys|buying|purchase|order|orders|ordering|checkout|check out|book|booking|" +
            "reserve|subscribe|unsubscribe|donate|tip|transfer|withdraw|bid|" +
            "delete|deletes|deleting|remove|removes|removing|erase|reset|format|uninstall|clear all|discard|" +
            "post|posts|posting|publish|share|shares|sharing|tweet|comment|reply|replies|replying|submit|submits|submitting|" +
            "call|calls|calling|dial|install|installs|installing|allow|allows|allowing|grant|accept|accepts|agree|authorize|authorise|approve|" +
            "sign out|log out|block|blocks|unfriend|unfollow|confirm|confirms|confirming|transact|turn off|disable)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Android's own dialogs for permissions and installing apps. */
    private val guarded = Regex("packageinstaller|permissioncontroller", RegexOption.IGNORE_CASE)

    fun needsApproval(app: String, vararg descriptions: String): Boolean =
        guarded.containsMatchIn(app) || descriptions.any { important.containsMatchIn(it) }
}
