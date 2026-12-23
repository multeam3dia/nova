package de.nova.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.nova.player.core.Card

/**
 * Keeps the extra pages of "Mehr laden" while the user opens a title page and
 * comes back. The home screen clears this state on a section or category
 * change, so the entries only close on purpose.
 */
internal class HomeFeedState {
    // Beliebt: extra pages of the chosen group.
    var popularGroup by mutableStateOf<String?>(null)
    var popularExtra by mutableStateOf<List<Card>>(emptyList())
    var popularPage by mutableStateOf(0)
    var popularDone by mutableStateOf(false)

    // A–Z: loaded pages of the chosen letter.
    var alphabetLetter by mutableStateOf<String?>(null)
    var alphabetItems by mutableStateOf<List<Card>>(emptyList())
    var alphabetPage by mutableStateOf(1)
    var alphabetAllLoaded by mutableStateOf(false)

    // Genre: extra pages of the chosen genre.
    var genreSlug by mutableStateOf<String?>(null)
    var genreExtra by mutableStateOf<List<Card>>(emptyList())
    var genrePage by mutableStateOf(1)
    var genreDone by mutableStateOf(false)

    fun clear() {
        popularGroup = null
        popularExtra = emptyList()
        popularPage = 0
        popularDone = false
        alphabetLetter = null
        alphabetItems = emptyList()
        alphabetPage = 1
        alphabetAllLoaded = false
        genreSlug = null
        genreExtra = emptyList()
        genrePage = 1
        genreDone = false
    }
}
