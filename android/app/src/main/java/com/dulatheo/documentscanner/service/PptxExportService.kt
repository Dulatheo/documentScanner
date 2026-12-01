package com.dulatheo.documentscanner.service

import android.graphics.Bitmap
import com.dulatheo.documentscanner.util.PageRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipOutputStream

/**
 * Exports a document as a PowerPoint (.pptx) file — a Premium format
 * (DESIGN_SPEC §5/§9 "Office format export"): one slide per page, each a
 * picture of the flattened page (same rendering as JPG export). There's no
 * real "slide content" to extract from a scan beyond the page image itself
 * — see DESIGN_SPEC §9 for why richer slide content is a separate, bigger
 * feature.
 *
 * The slide size follows the first page's aspect ratio (21cm wide), and
 * every page is aspect-fit and centered on its slide, so A4 scans and
 * landscape photos aren't stretched. The package carries the parts
 * PowerPoint requires (a theme for the master, a layout link on every
 * slide) — without them it reports the file as damaged and offers a
 * repair. Mirrors iOS `PptxExportService`.
 */
object PptxExportService {
    /** 21cm in EMU (360,000 EMU per cm). */
    private const val SLIDE_WIDTH_EMU = 7_560_000L
    /** PowerPoint's allowed slide-dimension range (1in…56in). */
    private const val SLIDE_MIN_EMU = 914_400L
    private const val SLIDE_MAX_EMU = 51_206_400L

    private data class SlideSize(val cx: Long, val cy: Long)

    fun buildPptx(pages: List<ExportPage>, outFile: File): File {
        ZipOutputStream(FileOutputStream(outFile)).use { zip ->
            // Pages are streamed one at a time (only one bitmap in memory);
            // the slide size comes from the first page, so presentation.xml
            // is written after the slides — entry order in a ZIP is free.
            var size: SlideSize? = null
            pages.forEachIndexed { index, page ->
                val slideNumber = index + 1
                val flat = PageRenderer.flatten(page.imagePath, page.ocrLines, page.signature, page.brightness, page.contrast)
                val slideSize = size ?: slideSizeFor(flat.width, flat.height).also { size = it }
                val bytes = ByteArrayOutputStream().use { out ->
                    flat.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    out.toByteArray()
                }
                val picture = pictureXml(slideNumber, fittedFrame(flat.width, flat.height, slideSize))
                flat.recycle()
                zip.writeEntry("ppt/slides/slide$slideNumber.xml", slideXml(picture))
                zip.writeEntry("ppt/slides/_rels/slide$slideNumber.xml.rels", slideRelsXml(slideNumber))
                zip.writeEntry("ppt/media/image$slideNumber.jpeg", bytes)
            }
            // An empty document still needs one (blank) slide for the
            // presentation's slide list to point at.
            if (pages.isEmpty()) {
                zip.writeEntry("ppt/slides/slide1.xml", slideXml(""))
                zip.writeEntry("ppt/slides/_rels/slide1.xml.rels", slideRelsXml(null))
            }
            val slideCount = maxOf(pages.size, 1)
            zip.writeEntry("[Content_Types].xml", contentTypesXml(slideCount))
            zip.writeEntry("_rels/.rels", ROOT_RELS)
            zip.writeEntry("ppt/presentation.xml", presentationXml(slideCount, size ?: slideSizeFor(210, 297)))
            zip.writeEntry("ppt/_rels/presentation.xml.rels", presentationRelsXml(slideCount))
            zip.writeEntry("ppt/presProps.xml", PRES_PROPS_XML)
            zip.writeEntry("ppt/theme/theme1.xml", THEME_XML)
            zip.writeEntry("ppt/slideMasters/slideMaster1.xml", SLIDE_MASTER_XML)
            zip.writeEntry("ppt/slideMasters/_rels/slideMaster1.xml.rels", SLIDE_MASTER_RELS_XML)
            zip.writeEntry("ppt/slideLayouts/slideLayout1.xml", SLIDE_LAYOUT_XML)
            zip.writeEntry("ppt/slideLayouts/_rels/slideLayout1.xml.rels", SLIDE_LAYOUT_RELS_XML)
        }
        return outFile
    }

    /** 21cm wide, height from the page's aspect ratio, clamped to what PowerPoint accepts. */
    private fun slideSizeFor(width: Int, height: Int): SlideSize {
        if (width <= 0 || height <= 0) return SlideSize(SLIDE_WIDTH_EMU, 10_692_000L)
        val cy = Math.round(SLIDE_WIDTH_EMU.toDouble() * height / width)
        return SlideSize(SLIDE_WIDTH_EMU, cy.coerceIn(SLIDE_MIN_EMU, SLIDE_MAX_EMU))
    }

    private data class Frame(val x: Long, val y: Long, val cx: Long, val cy: Long)

    /** The largest frame with the image's aspect ratio that fits the slide, centered. */
    private fun fittedFrame(width: Int, height: Int, slide: SlideSize): Frame {
        if (width <= 0 || height <= 0) return Frame(0, 0, slide.cx, slide.cy)
        val scale = minOf(slide.cx.toDouble() / width, slide.cy.toDouble() / height)
        val cx = Math.round(width * scale)
        val cy = Math.round(height * scale)
        return Frame((slide.cx - cx) / 2, (slide.cy - cy) / 2, cx, cy)
    }

    private fun pictureXml(page: Int, f: Frame) =
        "<p:pic><p:nvPicPr><p:cNvPr id=\"2\" name=\"Page $page\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>" +
            "<p:blipFill><a:blip r:embed=\"rId2\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>" +
            "<p:spPr><a:xfrm><a:off x=\"${f.x}\" y=\"${f.y}\"/><a:ext cx=\"${f.cx}\" cy=\"${f.cy}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>"

    private fun slideXml(picture: String) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">" +
            "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>" +
            picture +
            "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"

    /** rId1 is the slide's layout (required by PowerPoint); rId2 the page image. */
    private fun slideRelsXml(imageNumber: Int?): String {
        val image = if (imageNumber == null) "" else
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/image$imageNumber.jpeg\"/>"
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
            image + "</Relationships>"
    }

    private fun presentationXml(slideCount: Int, size: SlideSize): String {
        val sldIds = StringBuilder()
        for (i in 0 until slideCount) {
            sldIds.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">" +
            "<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>" +
            "<p:sldIdLst>$sldIds</p:sldIdLst><p:sldSz cx=\"${size.cx}\" cy=\"${size.cy}\"/>" +
            "<p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>"
    }

    private fun presentationRelsXml(slideCount: Int): String {
        val rels = StringBuilder(
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>"
        )
        for (i in 0 until slideCount) {
            rels.append("<Relationship Id=\"rId${i + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide${i + 1}.xml\"/>")
        }
        rels.append("<Relationship Id=\"rId${slideCount + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps\" Target=\"presProps.xml\"/>")
        rels.append("<Relationship Id=\"rId${slideCount + 3}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>")
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$rels</Relationships>"
    }

    private fun contentTypesXml(slideCount: Int): String {
        val overrides = StringBuilder()
        for (i in 1..slideCount) {
            overrides.append("<Override PartName=\"/ppt/slides/slide$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
            "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>" +
            "<Override PartName=\"/ppt/presProps.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presProps+xml\"/>" +
            "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>" +
            "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>" +
            "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>$overrides</Types>"
    }

    private const val ROOT_RELS =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>"

    private const val SLIDE_MASTER_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:sldMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">" +
            "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>" +
            "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>" +
            "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>" +
            "<p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz=\"4400\"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz=\"2800\"/></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>"

    private const val SLIDE_MASTER_RELS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/></Relationships>"

    private const val SLIDE_LAYOUT_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:sldLayout xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" type=\"blank\" preserve=\"1\">" +
            "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>" +
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

    private const val SLIDE_LAYOUT_RELS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>"
    private const val PRES_PROPS_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:presentationPr xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>"

    /** Minimal Office theme — a slide master must reference one. */
    private const val THEME_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Office Theme\"><a:themeElements><a:clrScheme name=\"Office\"><a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2><a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1><a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2><a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3><a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4><a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5><a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6><a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink><a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme><a:fontScheme name=\"Office\"><a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme><a:fmtScheme name=\"Office\"><a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"12700\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln><a:ln w=\"19050\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"
}
