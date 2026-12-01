import CoreText
import PDFKit
import UIKit

/// Builds a multi-page PDF from a document's pages, embedding recognized
/// text as an invisible (rendering-mode 3) text layer over each OCR'd line
/// so the page image stays visually unchanged but the PDF becomes
/// searchable/selectable — the same trick "OCR a PDF" tools use.
enum PDFExportService {
    /// `password`, when non-nil/non-empty, is a Premium feature
    /// (DESIGN_SPEC §5/§9 "PDF password protection") — the caller is
    /// responsible for the premium check; this just does the encryption.
    /// The same password is used as both the PDF's user (open) and owner
    /// (permissions) password — this app has no separate "restrict editing
    /// but allow opening" concept to justify two different passwords.
    ///
    /// Fails closed: when `password` is given, no unencrypted file is ever
    /// written to the export folder, and if encryption can't be applied and
    /// verified this throws instead of returning a plain PDF.
    static func makePDF(for document: DocumentModel, password: String? = nil) throws -> URL {
        let pages = document.orderedPages
        let renderer = UIGraphicsPDFRenderer(bounds: .zero)

        let data = renderer.pdfData { context in
            for page in pages {
                guard let base = ImageStore.load(page.imagePath) else { continue }
                let flattened = PageRenderer.flatten(
                    base: base,
                    highlightRegions: page.highlightRegions,
                    signature: page.signature
                )
                let pageRect = CGRect(origin: .zero, size: flattened.size)
                context.beginPage(withBounds: pageRect, pageInfo: [:])
                flattened.draw(in: pageRect)
                drawInvisibleTextLayer(lines: page.ocrLines, in: context.cgContext, pageSize: flattened.size)
            }
        }

        let filename = sanitizedFilename(document.name) + ".pdf"
        guard let password else {
            return try ImageStore.writeExportFileThrowing(data: data, filename: filename)
        }
        let encrypted = try encryptedPDFData(data, password: password)
        return try ImageStore.writeExportFileThrowing(data: encrypted, filename: filename)
    }

    enum ExportError: Error {
        case blankPassword
        case encryptionFailed
    }

    /// Encrypts `data` via PDFKit into a scratch file, then re-opens it to
    /// check it is encrypted, locked without the password and unlockable
    /// with it — `PDFDocument.write(to:withOptions:)` only reports failure
    /// through its `Bool` result, so success has to be verified explicitly.
    private static func encryptedPDFData(_ data: Data, password: String) throws -> Data {
        guard !password.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw ExportError.blankPassword
        }
        guard let pdfDocument = PDFDocument(data: data) else { throw ExportError.encryptionFailed }
        let scratch = FileManager.default.temporaryDirectory
            .appendingPathComponent("encrypt-\(UUID().uuidString).pdf")
        defer { try? FileManager.default.removeItem(at: scratch) }
        // PDFKit/Core Graphics only offer the RC4 security handler; 128 bits
        // is its maximum. Set explicitly: an unsupported value (e.g. 256)
        // is silently downgraded to 40-bit.
        let written = pdfDocument.write(to: scratch, withOptions: [
            .userPasswordOption: password,
            .ownerPasswordOption: password,
            PDFDocumentWriteOption(rawValue: kCGPDFContextEncryptionKeyLength as String): 128,
        ])
        guard written,
              let check = PDFDocument(url: scratch),
              check.isEncrypted,
              check.isLocked,
              check.unlock(withPassword: password)
        else { throw ExportError.encryptionFailed }
        return try Data(contentsOf: scratch)
    }

    /// Draws each recognized line's text at its bounding box using Core
    /// Text with an invisible text-rendering mode: it contributes to the
    /// PDF's text/selection layer without changing what's visible.
    private static func drawInvisibleTextLayer(lines: [OCRLine], in cgContext: CGContext, pageSize: CGSize) {
        guard !lines.isEmpty else { return }
        cgContext.saveGState()
        cgContext.setTextDrawingMode(.invisible)

        // UIGraphicsPDFRenderer's context is flipped to UIKit convention
        // (origin top-left, y down) so `UIImage.draw(in:)` above lands
        // correctly. Core Text expects standard PDF convention (origin
        // bottom-left, y up), so undo the flip just for text drawing —
        // then Vision's bottom-left-normalized boxes map directly.
        cgContext.translateBy(x: 0, y: pageSize.height)
        cgContext.scaleBy(x: 1, y: -1)
        cgContext.textMatrix = .identity

        for line in lines {
            let box = line.normalizedBox.cgRect
            let rectHeight = box.size.height * pageSize.height
            let fontSize = max(rectHeight * 0.82, 4)
            let font = CTFontCreateWithName("Helvetica" as CFString, fontSize, nil)
            let attributes: [NSAttributedString.Key: Any] = [
                .font: font,
                .foregroundColor: UIColor.black.cgColor,
            ]
            let attributed = NSAttributedString(string: line.text, attributes: attributes)
            let ctLine = CTLineCreateWithAttributedString(attributed)

            let originX = box.origin.x * pageSize.width
            let originY = box.origin.y * pageSize.height

            cgContext.textPosition = CGPoint(x: originX, y: originY)
            CTLineDraw(ctLine, cgContext)
        }
        cgContext.restoreGState()
    }

    static func sanitizedFilename(_ name: String) -> String {
        let invalid = CharacterSet(charactersIn: "/\\?%*|\"<>:")
        return name.components(separatedBy: invalid).joined(separator: "-")
    }
}
