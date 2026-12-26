package io.github.crossbowcraft13.openvoice.screen;

/** What OpenVoice asks of the helper that Shizuku runs for it. Kept to what background apps need. */
interface IHiddenDisplay {
    /** Creates the display, or returns the existing one's id. */
    int open(int width, int height, int dpi) = 1;

    /** Starts an app's main screen there. Returns what went wrong, or null. */
    String launch(String component) = 2;

    void back() = 3;

    /** Removes the display and the apps on it. */
    void close() = 4;

    /** Shizuku calls this number to end the helper. */
    void destroy() = 16777114;
}
