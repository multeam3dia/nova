package de.nova.player

import de.nova.player.core.Net
import org.junit.Assert.assertEquals
import org.junit.Test

class NetHtmlTest {

    @Test
    fun namedEntitiesAreDecoded() {
        assertEquals(
            "A & B < C > D \"x\" 'y'",
            Net.unescapeHtml("A &amp; B &lt; C &gt; D &quot;x&quot; &apos;y&apos;")
        )
        assertEquals(
            "äöü ÄÖÜ ß – …",
            Net.unescapeHtml("&auml;&ouml;&uuml; &Auml;&Ouml;&Uuml; &szlig; &ndash; &hellip;")
        )
    }

    @Test
    fun allNamedEntitiesAreDecoded() {
        assertEquals("É ô À", Net.unescapeHtml("&Eacute; &ocirc; &Agrave;"))
    }

    @Test
    fun numericEntitiesAreDecoded() {
        assertEquals("ü Ü ü", Net.unescapeHtml("&#252; &#xDC; &#xfc;"))
    }

    @Test
    fun tagsAreRemovedLikeText() {
        assertEquals("Titel mehr", Net.unescapeHtml("<b>Titel</b><br>mehr"))
        assertEquals("nur Text", Net.unescapeHtml("<div>nur <i>Text</i></div>"))
        assertEquals("Satz eins. Satz zwei.", Net.unescapeHtml("<p>Satz eins.</p><p>Satz zwei.</p>"))
    }

    @Test
    fun scriptAndStyleContentIsRemoved() {
        assertEquals("Text", Net.unescapeHtml("<p>Text</p><script>alert(1)</script>"))
        assertEquals("Text", Net.unescapeHtml("<style>p{color:red}</style><p>Text</p>"))
    }

    @Test
    fun unknownEntitiesStayUnchanged() {
        assertEquals("x &foo; y", Net.unescapeHtml("x &foo; y"))
        assertEquals("&#xZZ;", Net.unescapeHtml("&#xZZ;"))
    }

    @Test
    fun plainTextIsTrimmedAndBlankFallsBack() {
        assertEquals("Kein Netz", Net.unescapeHtml("Kein Netz"))
        assertEquals("a  b", Net.unescapeHtml("  a  b "))
        assertEquals("<b></b>", Net.unescapeHtml("<b></b>"))
    }
}
