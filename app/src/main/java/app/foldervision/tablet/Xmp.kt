package app.foldervision.tablet

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import javax.xml.parsers.DocumentBuilderFactory

/** Leest en wijzigt het aantal sterren in XMP, de standaard die ook Adobe Bridge gebruikt. */
object Xmp {
    private const val NAMESPACE = "http://ns.adobe.com/xap/1.0/"
    private const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    private const val PADDING = 2048
    private const val PACKET_END = "<?xpacket end="

    fun rating(packet: String): Int {
        val range = ratingRange(packet) ?: return 0
        // Bridge bewaart 'afgewezen' als -1; dat telt hier als geen sterren.
        return packet.substring(range).trim().toDoubleOrNull()?.toInt()?.coerceIn(0, 5) ?: 0
    }

    /** Wijzigt enkel de sterren, en houdt het pakket waar mogelijk even lang. */
    fun withRating(packet: String?, rating: Int): String {
        require(rating in 0..5)
        val result = when {
            packet.isNullOrBlank() -> create(rating)
            else -> ratingRange(packet)?.let { packet.replaceRange(it, rating.toString()) } ?: insert(packet, rating)
        }.let { if (packet.isNullOrBlank()) it else keepLength(it, packet.toByteArray(UTF_8).size) }
        if (parsedRating(result) != rating) throw IOException("Unexpected XMP structure")
        return result
    }

    private fun prefixes(text: String, namespace: String) =
        Regex("""xmlns:([\w.-]+)\s*=\s*["']${Regex.escape(namespace)}["']""").findAll(text).map { it.groupValues[1] }.distinct()

    private fun ratingRange(packet: String): IntRange? = prefixes(packet, NAMESPACE).firstNotNullOfOrNull { prefix ->
        val name = Regex.escape("$prefix:Rating")
        (Regex("""(?<=\s)$name\s*=\s*"([^"]*)"""").find(packet)
            ?: Regex("""(?<=\s)$name\s*=\s*'([^']*)'""").find(packet)
            ?: Regex("""<$name(?:\s[^>]*)?>([^<]*)</$name\s*>""").find(packet))
            ?.groups?.get(1)?.range
    }

    private fun insert(packet: String, rating: Int): String {
        val rdf = prefixes(packet, RDF).firstOrNull() ?: throw IOException("XMP without RDF")
        val tag = Regex("""<${Regex.escape(rdf)}:Description((?:\s+[\w:.-]+\s*=\s*(?:"[^"]*"|'[^']*'))*+)\s*/?>""").find(packet)
            ?: throw IOException("XMP without description")
        val attributes = tag.groups[1]!!
        val declared = prefixes(attributes.value, NAMESPACE).firstOrNull()
        val added = if (declared != null) " $declared:Rating=\"$rating\"" else " xmlns:xmp=\"$NAMESPACE\" xmp:Rating=\"$rating\""
        return StringBuilder(packet).insert(attributes.range.last + 1, added).toString()
    }

    /** Achteraan staan spaties die net hiervoor dienen. */
    private fun keepLength(packet: String, length: Int): String {
        val end = packet.lastIndexOf(PACKET_END)
        if (end < 0) return packet
        val difference = packet.toByteArray(UTF_8).size - length
        if (difference < 0) return StringBuilder(packet).insert(end, " ".repeat(-difference)).toString()
        val spare = end - packet.substring(0, end).trimEnd(' ', '\n', '\r', '\t').length
        return packet.removeRange(end - minOf(spare, difference), end)
    }

    private fun create(rating: Int) = """
        |<?xpacket begin="${'\uFEFF'}" id="W5M0MpCehiHzreSzNTczkc9d"?>
        |<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="$RDF">
        |<rdf:Description rdf:about="" xmlns:xmp="$NAMESPACE" xmp:Rating="$rating"/>
        |</rdf:RDF></x:xmpmeta>
        |${" ".repeat(PADDING)}
        |<?xpacket end="w"?>
    """.trimMargin()

    /** Leest het resultaat na met een echte XML-lezer, voor er iets in een foto terechtkomt. */
    private fun parsedRating(packet: String): Int? {
        if ("<!DOCTYPE" in packet) return null
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(packet.trim('\uFEFF', '\u0000', ' ', '\n', '\r').toByteArray(UTF_8)))
            val nodes = document.getElementsByTagNameNS("*", "*")
            (0 until nodes.length).map { nodes.item(it) as Element }.firstNotNullOfOrNull { element ->
                when {
                    element.hasAttributeNS(NAMESPACE, "Rating") -> element.getAttributeNS(NAMESPACE, "Rating")
                    element.namespaceURI == NAMESPACE && element.localName == "Rating" -> element.textContent
                    else -> null
                }
            }?.trim()?.toInt()
        }.getOrNull()
    }
}
