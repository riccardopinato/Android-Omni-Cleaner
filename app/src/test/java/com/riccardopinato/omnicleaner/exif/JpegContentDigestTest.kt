package com.riccardopinato.omnicleaner.exif

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class JpegContentDigestTest {
    @Test
    fun ignoresExifPayloadButProtectsImageData() {
        val first = jpeg(
            exifPayload = byteArrayOf(1, 2, 3),
            imagePayload = byteArrayOf(10, 20, 30, 40),
        )
        val second = jpeg(
            exifPayload = byteArrayOf(9, 8, 7, 6),
            imagePayload = byteArrayOf(10, 20, 30, 40),
        )
        val changedImage = jpeg(
            exifPayload = byteArrayOf(1, 2, 3),
            imagePayload = byteArrayOf(10, 20, 99, 40),
        )

        val firstDigest = JpegContentDigest.read(ByteArrayInputStream(first))
        val secondDigest = JpegContentDigest.read(ByteArrayInputStream(second))
        val changedDigest = JpegContentDigest.read(ByteArrayInputStream(changedImage))

        assertArrayEquals(firstDigest, secondDigest)
        assertFalse(firstDigest.contentEquals(changedDigest))
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsMpfMultiImageJpeg() {
        val bytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE2.toByte(),
            0x00, 0x06,
            'M'.code.toByte(), 'P'.code.toByte(), 'F'.code.toByte(), 0x00,
            0xFF.toByte(), 0xDA.toByte(),
            0x00, 0x02,
            0x01,
            0xFF.toByte(), 0xD9.toByte(),
        )

        JpegContentDigest.read(ByteArrayInputStream(bytes))
    }


    @Test(expected = IllegalStateException::class)
    fun blocksXmpGpsSidecarBeforeClaimingCleanLocation() {
        val xmpHeader = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        val xmp = "<rdf:Description exif:GPSLatitude=\"45,30\" />"
            .toByteArray(Charsets.UTF_8)
        JpegContentDigest.read(
            ByteArrayInputStream(jpegWithAuxiliarySegment(0xE1, xmpHeader + xmp)),
            forbidAuxiliaryMetadata = true,
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksIptcLocationSegments() {
        JpegContentDigest.read(
            ByteArrayInputStream(jpegWithAuxiliarySegment(0xED, byteArrayOf(1, 2, 3))),
            forbidAuxiliaryMetadata = true,
        )
    }

    @Test
    fun permitsCleanExifOnlyJpegInGpsPrivacyMode() {
        val bytes = jpeg(exifPayload = byteArrayOf(1, 2, 3), imagePayload = byteArrayOf(3, 2, 1))
        assertArrayEquals(
            JpegContentDigest.read(ByteArrayInputStream(bytes)),
            JpegContentDigest.read(ByteArrayInputStream(bytes), forbidAuxiliaryMetadata = true),
        )
    }

    @Test
    fun blocksAuxiliaryMarkersAfterFirstScanInGpsMode() {
        val xmp = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII) +
            """<rdf:Description exif:GPSLatitude="45,30" />""".toByteArray(Charsets.UTF_8)
        val exif = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 2, 3)
        for ((marker, bytes) in listOf(
            0xE1 to xmp,
            0xE1 to exif,
            0xED to byteArrayOf(1, 2, 3),
            0xFE to "location=45,30".toByteArray(Charsets.US_ASCII),
        )) {
            val input = jpegScanPrefix() + byteArrayOf(0x31) + segment(marker, bytes) +
                segment(0xDA, byteArrayOf()) + byteArrayOf(0x32, 0xFF.toByte(), 0xD9.toByte())
            val failure = assertThrows(IllegalStateException::class.java) {
                JpegContentDigest.read(ByteArrayInputStream(input), forbidAuxiliaryMetadata = true)
            }
            assertTrue(failure.message.orEmpty().contains("auxiliary metadata after first SOS"))
            // Non-location processing retains the same existing digest behavior.
            JpegContentDigest.read(ByteArrayInputStream(input))
        }
    }

    @Test
    fun rejectsTrailingPayloadOrMissingEoiInGpsMode() {
        val complete = jpegScanPrefix() + byteArrayOf(0x34, 0xFF.toByte(), 0xD9.toByte())
        val trailing = complete + "location=45,30".toByteArray(Charsets.US_ASCII)
        val failure = assertThrows(IllegalStateException::class.java) {
            JpegContentDigest.read(ByteArrayInputStream(trailing), forbidAuxiliaryMetadata = true)
        }
        assertTrue(failure.message.orEmpty().contains("trailing data"))
        JpegContentDigest.read(ByteArrayInputStream(trailing)) // existing non-GPS path unchanged

        val truncated = jpegScanPrefix() + byteArrayOf(0x31, 0x32)
        assertThrows(IllegalStateException::class.java) {
            JpegContentDigest.read(ByteArrayInputStream(truncated), forbidAuxiliaryMetadata = true)
        }
    }

    @Test
    fun permitsStuffedRestartAndOrdinaryInterScanMarkerStructure() {
        // Marker-level fixture, not a decoded photograph. FF E1 inside the
        // length-delimited table is data, not a separate APP1 marker.
        val input = jpegScanPrefix() +
            byteArrayOf(0x31, 0xFF.toByte(), 0x00, 0xE1.toByte(), 0xFF.toByte(), 0xD0.toByte()) +
            segment(0xC4, byteArrayOf(0xFF.toByte(), 0xE1.toByte())) +
            segment(0xDD, byteArrayOf(0x00, 0x01)) +
            segment(0xDA, byteArrayOf()) +
            byteArrayOf(0x32, 0xFF.toByte(), 0xFF.toByte(), 0xD9.toByte())
        assertArrayEquals(
            JpegContentDigest.read(ByteArrayInputStream(input)),
            JpegContentDigest.read(ByteArrayInputStream(input), forbidAuxiliaryMetadata = true),
        )
    }

    @Test
    fun rejectsNonEntropyBytesBetweenScanSegmentsInGpsMode() {
        val input = jpegScanPrefix() + byteArrayOf(0x31) +
            segment(0xC4, byteArrayOf(1, 2)) + byteArrayOf(0x32, 0xFF.toByte(), 0xD9.toByte())
        assertThrows(IllegalStateException::class.java) {
            JpegContentDigest.read(ByteArrayInputStream(input), forbidAuxiliaryMetadata = true)
        }
    }

    private fun jpegScanPrefix(): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + segment(0xDA, byteArrayOf())

    private fun segment(marker: Int, payload: ByteArray): ByteArray {
        val length = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()) +
            payload
    }

    private fun jpegWithAuxiliarySegment(marker: Int, segment: ByteArray): ByteArray {
        val length = segment.size + 2
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), marker.toByte(),
            (length shr 8).toByte(), length.toByte()) +
            segment +
            byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0x31,
                0xFF.toByte(), 0xD9.toByte())
    }
    private fun jpeg(
        exifPayload: ByteArray,
        imagePayload: ByteArray,
    ): ByteArray {
        val exifHeader = byteArrayOf(
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
        )
        val appPayload = exifHeader + exifPayload
        val appLength = appPayload.size + 2

        return buildList<Byte> {
            add(0xFF.toByte())
            add(0xD8.toByte())
            add(0xFF.toByte())
            add(0xE1.toByte())
            add((appLength shr 8).toByte())
            add(appLength.toByte())
            addAll(appPayload.toList())
            add(0xFF.toByte())
            add(0xDA.toByte())
            add(0x00)
            add(0x02)
            addAll(imagePayload.toList())
            add(0xFF.toByte())
            add(0xD9.toByte())
        }.toByteArray()
    }
}
