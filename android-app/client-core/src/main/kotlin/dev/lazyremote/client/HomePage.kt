package dev.lazyremote.client

/** The pages of the first screen, which has no session and no network. */
enum class HomePage { HOME, ADDRESS, SCANNER, SETTINGS, LICENSES }

/** The page Back goes to from [page], or null when Back belongs to the system, which leaves the app. */
fun pageBehind(page: HomePage): HomePage? = when (page) {
    HomePage.HOME -> null
    // Back on the QR reader does what its button to type the address does.
    HomePage.SCANNER -> HomePage.ADDRESS
    HomePage.ADDRESS, HomePage.SETTINGS -> HomePage.HOME
    HomePage.LICENSES -> HomePage.SETTINGS
}
