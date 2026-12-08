package org.un1box.android

import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import org.xml.sax.InputSource
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Extracts only the iBSS selected by the IPSW's own BuildManifest for the N72 / 7E18 identity.
 *
 * This is intentionally not a filename guess: the board/build are checked first, then the component
 * path is read from the matching BuildIdentity. The pinned digest prevents a different signed image
 * or a mislabeled IPSW from being uploaded to SecureROM.
 */
internal object N72IbsSExtractor {
    const val BUILD = "7E18"
    const val BOARD = "n72ap"
    const val PRODUCT_TYPE = "iPod2,1"
    const val EXPECTED_SHA1 = "6e4a1edc0316d03eb22da79c4690f9c9144bbf2b"
    private const val MAX_IBSS_BYTES = 32L * 1024L * 1024L
    private const val MANIFEST_ENTRY = "BuildManifest.plist"

    data class Extracted(val file: File, val archivePath: String, val sha1: String)

    fun extract(ipsw: File, destinationDirectory: File): Extracted {
        require(ipsw.isFile && ipsw.length() > 0L) { "The selected IPSW file is missing or empty" }
        destinationDirectory.mkdirs()
        require(destinationDirectory.isDirectory) { "Cannot create the temporary iBSS directory" }

        ZipFile(ipsw).use { zip ->
            val manifestEntry = zip.getEntry(MANIFEST_ENTRY)
                ?: error("This IPSW has no BuildManifest.plist")
            require(manifestEntry.size in 1..(8L * 1024L * 1024L)) { "BuildManifest.plist has an invalid size" }
            val manifestBytes = zip.getInputStream(manifestEntry).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size().toLong() + n <= 8L * 1024L * 1024L) { "BuildManifest.plist is too large" }
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            val root = parsePlist(manifestBytes)
            require(root["ProductBuildVersion"] == BUILD) {
                "Wrong firmware build: expected $BUILD, found ${root["ProductBuildVersion"] ?: "unknown"}"
            }
            require(root["ProductVersion"] == "3.1.3") {
                "Wrong iOS version: expected 3.1.3, found ${root["ProductVersion"] ?: "unknown"}"
            }
            val supported = root["SupportedProductTypes"] as? List<*>
            require(supported?.contains(PRODUCT_TYPE) == true) { "This IPSW does not support $PRODUCT_TYPE" }

            val identities = root["BuildIdentities"] as? List<*>
                ?: error("BuildManifest.plist has no BuildIdentities")
            val matching = identities.asSequence().filterIsInstance<Map<*, *>>().firstOrNull { identity ->
                val info = identity["Info"] as? Map<*, *>
                info?.get("DeviceClass") == BOARD &&
                    (identity["Manifest"] as? Map<*, *>)?.get("iBSS") is Map<*, *>
            } ?: error("No $BOARD BuildIdentity with an iBSS component was found")

            val manifest = matching["Manifest"] as? Map<*, *> ?: error("Selected BuildIdentity has no Manifest")
            val component = manifest["iBSS"] as? Map<*, *> ?: error("Selected BuildIdentity has no iBSS")
            val info = component["Info"] as? Map<*, *> ?: error("The iBSS component has no Info dictionary")
            val path = info["Path"] as? String ?: error("The iBSS component has no archive Path")
            require(path.startsWith("Firmware/") && !path.startsWith("/") &&
                path.split('/').none { it == ".." || it.isEmpty() }) { "Unsafe iBSS archive path" }

            val entry = zip.getEntry(path) ?: error("The BuildManifest iBSS file is missing: $path")
            require(!entry.isDirectory && entry.size in 1..MAX_IBSS_BYTES) { "The iBSS component has an invalid size" }
            val output = File.createTempFile("n72-7E18-ibss-", ".img3", destinationDirectory)
            try {
                val digest = MessageDigest.getInstance("SHA-1")
                var total = 0L
                ZipFile(ipsw).use { source ->
                    val sourceEntry = source.getEntry(path) ?: error("The iBSS archive entry disappeared")
                    source.getInputStream(sourceEntry).use { input ->
                        FileOutputStream(output).use { sink ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                require(total <= MAX_IBSS_BYTES) { "The iBSS component exceeds the size limit" }
                                digest.update(buffer, 0, n)
                                sink.write(buffer, 0, n)
                            }
                            sink.fd.sync()
                        }
                    }
                }
                val sha1 = digest.digest().joinToString("") { "%02x".format(it) }
                require(total > 0L && sha1 == EXPECTED_SHA1) {
                    "The extracted iBSS does not match the verified N72 / 7E18 image (SHA-1 mismatch)"
                }
                return Extracted(output, path, sha1)
            } catch (e: Exception) {
                output.delete()
                throw e
            }
        }
    }

    private fun parsePlist(bytes: ByteArray): Map<String, Any?> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            // Android's bundled XML parser varies by API/vendor. Some builds reject one or
            // more optional SAX feature URIs; do not let that prevent IPSW preparation.
            // The builder below also installs a resolver that refuses every external entity.
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            runCatching { isXIncludeAware = false }
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
        val document = builder.parse(bytes.inputStream())
        val plist = document.documentElement
        require(plist.tagName == "plist") { "BuildManifest.plist is not an XML property list" }
        return readValue(plist.childElements().firstOrNull() ?: error("Empty BuildManifest.plist")) as? Map<String, Any?>
            ?: error("BuildManifest.plist root is not a dictionary")
    }

    private fun readValue(element: Element): Any? = when (element.tagName) {
        "dict" -> {
            val children = element.childElements()
            require(children.size % 2 == 0) { "Malformed property-list dictionary" }
            val result = linkedMapOf<String, Any?>()
            var index = 0
            while (index < children.size) {
                val key = children[index]
                require(key.tagName == "key") { "Malformed property-list dictionary key" }
                result[key.textContent] = readValue(children[index + 1])
                index += 2
            }
            result
        }
        "array" -> element.childElements().map(::readValue)
        "string", "date" -> element.textContent
        "integer" -> element.textContent.toLongOrNull() ?: error("Invalid property-list integer")
        "true" -> true
        "false" -> false
        "data" -> element.textContent.trim()
        else -> error("Unsupported property-list element: ${element.tagName}")
    }

    private fun Element.childElements(): List<Element> {
        val result = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element) result += node
        }
        return result
    }
}
