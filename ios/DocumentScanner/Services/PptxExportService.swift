import UIKit

/// Exports a document as a PowerPoint (.pptx) file — a Premium format
/// (DESIGN_SPEC §5/§9 "Office format export"): one slide per page, each a
/// picture of the flattened page (same rendering as JPG export). There's
/// no real "slide content" to extract from a scan beyond the page image
/// itself — see DESIGN_SPEC §9 for why richer slide content is a separate,
/// bigger feature.
///
/// The slide size follows the first page's aspect ratio (21cm wide), and
/// every page is aspect-fit and centered on its slide, so A4 scans and
/// landscape photos aren't stretched. The package carries the parts
/// PowerPoint requires (a theme for the master, a layout link on every
/// slide) — without them it reports the file as damaged and offers a
/// repair, even though Keynote/Quick Look open it fine.
enum PptxExportService {
    /// 21cm in EMU (360,000 EMU per cm).
    private static let slideWidthEMU = 7_560_000
    /// PowerPoint's allowed slide-dimension range (1in…56in).
    private static let slideDimensionRange = 914_400...51_206_400

    static func makePptx(for document: DocumentModel) -> URL {
        var zip = OOXMLZipWriter()
        let pages = document.orderedPages

        var slideSize: (cx: Int, cy: Int)?
        var images: [(data: Data, pixelSize: CGSize)] = []
        for page in pages {
            let base = ImageStore.load(page.imagePath) ?? UIImage()
            let flattened = PageRenderer.flatten(base: base, highlightRegions: page.highlightRegions, signature: page.signature)
            let jpegData = flattened.jpegData(compressionQuality: 0.85) ?? Data()
            let size = CGSize(width: flattened.size.width * flattened.scale, height: flattened.size.height * flattened.scale)
            if slideSize == nil { slideSize = slideSizeEMU(for: size) }
            images.append((jpegData, size))
        }
        // An empty document still needs one (blank) slide for the
        // presentation's slide list to point at.
        let size = slideSize ?? slideSizeEMU(for: CGSize(width: 210, height: 297))
        let slideCount = max(images.count, 1)

        zip.add(path: "[Content_Types].xml", string: contentTypesXML(slideCount: slideCount))
        zip.add(path: "_rels/.rels", string: rootRelsXML)
        zip.add(path: "ppt/presentation.xml", string: presentationXML(slideCount: slideCount, size: size))
        zip.add(path: "ppt/_rels/presentation.xml.rels", string: presentationRelsXML(slideCount: slideCount))
        zip.add(path: "ppt/presProps.xml", string: presPropsXML)
        zip.add(path: "ppt/theme/theme1.xml", string: themeXML)
        zip.add(path: "ppt/slideMasters/slideMaster1.xml", string: slideMasterXML)
        zip.add(path: "ppt/slideMasters/_rels/slideMaster1.xml.rels", string: slideMasterRelsXML)
        zip.add(path: "ppt/slideLayouts/slideLayout1.xml", string: slideLayoutXML)
        zip.add(path: "ppt/slideLayouts/_rels/slideLayout1.xml.rels", string: slideLayoutRelsXML)

        if images.isEmpty {
            zip.add(path: "ppt/slides/slide1.xml", string: slideXML(picture: ""))
            zip.add(path: "ppt/slides/_rels/slide1.xml.rels", string: slideRelsXML(imageNumber: nil))
        }
        for (index, image) in images.enumerated() {
            let slideNumber = index + 1
            let frame = fittedFrame(imagePixels: image.pixelSize, slide: size)
            zip.add(path: "ppt/slides/slide\(slideNumber).xml", string: slideXML(picture: pictureXML(page: slideNumber, frame: frame)))
            zip.add(path: "ppt/slides/_rels/slide\(slideNumber).xml.rels", string: slideRelsXML(imageNumber: slideNumber))
            zip.add(path: "ppt/media/image\(slideNumber).jpeg", data: image.data)
        }

        let filename = PDFExportService.sanitizedFilename(document.name) + ".pptx"
        return ImageStore.writeExportFile(data: zip.finalize(), filename: filename)
    }

    /// 21cm wide, height from the page's aspect ratio, both clamped to
    /// what PowerPoint accepts.
    private static func slideSizeEMU(for pixels: CGSize) -> (cx: Int, cy: Int) {
        guard pixels.width > 0, pixels.height > 0 else { return (slideWidthEMU, 10_692_000) }
        let height = Int((Double(slideWidthEMU) * Double(pixels.height / pixels.width)).rounded())
        return (slideWidthEMU, min(max(height, slideDimensionRange.lowerBound), slideDimensionRange.upperBound))
    }

    /// The largest frame with the image's aspect ratio that fits the
    /// slide, centered.
    private static func fittedFrame(imagePixels: CGSize, slide: (cx: Int, cy: Int)) -> (x: Int, y: Int, cx: Int, cy: Int) {
        guard imagePixels.width > 0, imagePixels.height > 0 else { return (0, 0, slide.cx, slide.cy) }
        let scale = min(Double(slide.cx) / Double(imagePixels.width), Double(slide.cy) / Double(imagePixels.height))
        let cx = Int((Double(imagePixels.width) * scale).rounded())
        let cy = Int((Double(imagePixels.height) * scale).rounded())
        return ((slide.cx - cx) / 2, (slide.cy - cy) / 2, cx, cy)
    }

    private static func pictureXML(page: Int, frame: (x: Int, y: Int, cx: Int, cy: Int)) -> String {
        "<p:pic><p:nvPicPr><p:cNvPr id=\"2\" name=\"Page \(page)\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>"
            + "<p:blipFill><a:blip r:embed=\"rId2\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>"
            + "<p:spPr><a:xfrm><a:off x=\"\(frame.x)\" y=\"\(frame.y)\"/><a:ext cx=\"\(frame.cx)\" cy=\"\(frame.cy)\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>"
    }

    private static func slideXML(picture: String) -> String {
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>\(picture)</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>
        """
    }

    /// rId1 is the slide's layout (required by PowerPoint); rId2 the page image.
    private static func slideRelsXML(imageNumber: Int?) -> String {
        var rels = "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>"
        if let imageNumber {
            rels += "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/image\(imageNumber).jpeg\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\(rels)</Relationships>
        """
    }

    private static func presentationXML(slideCount: Int, size: (cx: Int, cy: Int)) -> String {
        var sldIds = ""
        for i in 0..<slideCount {
            sldIds += "<p:sldId id=\"\(256 + i)\" r:id=\"rId\(i + 2)\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>\(sldIds)</p:sldIdLst><p:sldSz cx="\(size.cx)" cy="\(size.cy)"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>
        """
    }

    private static func presentationRelsXML(slideCount: Int) -> String {
        var rels = "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>"
        for i in 0..<slideCount {
            rels += "<Relationship Id=\"rId\(i + 2)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide\(i + 1).xml\"/>"
        }
        rels += "<Relationship Id=\"rId\(slideCount + 2)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps\" Target=\"presProps.xml\"/>"
        rels += "<Relationship Id=\"rId\(slideCount + 3)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>"
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\(rels)</Relationships>
        """
    }

    private static func contentTypesXML(slideCount: Int) -> String {
        var overrides = ""
        for i in 1...slideCount {
            overrides += "<Override PartName=\"/ppt/slides/slide\(i).xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>"
        }
        return """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="jpeg" ContentType="image/jpeg"/><Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/presProps.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presProps+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>\(overrides)</Types>
        """
    }

    private static let rootRelsXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/></Relationships>
    """

    private static let slideMasterXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz="4400"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz="2800"/></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:lvl1pPr><a:defRPr sz="1800"/></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>
    """

    private static let slideMasterRelsXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/></Relationships>
    """

    private static let slideLayoutXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>
    """

    private static let slideLayoutRelsXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>
    """
    private static let presPropsXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <p:presentationPr xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"/>
    """

    /// Minimal Office theme — a slide master must reference one.
    private static let themeXML = """
    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
    <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme"><a:themeElements><a:clrScheme name="Office"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="44546A"/></a:dk2><a:lt2><a:srgbClr val="E7E6E6"/></a:lt2><a:accent1><a:srgbClr val="4472C4"/></a:accent1><a:accent2><a:srgbClr val="ED7D31"/></a:accent2><a:accent3><a:srgbClr val="A5A5A5"/></a:accent3><a:accent4><a:srgbClr val="FFC000"/></a:accent4><a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="70AD47"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Office"><a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont></a:fontScheme><a:fmtScheme name="Office"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w="6350"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="12700"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="19050"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>
    """
}
