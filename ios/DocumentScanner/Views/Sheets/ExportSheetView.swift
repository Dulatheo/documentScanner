import SwiftUI

private struct ShareItem: Identifiable {
    let id = UUID()
    let urls: [URL]
}

/// Reports the natural height of whatever it's attached to as a
/// `.background`, via the standard `GeometryReader`-in-a-`.background` +
/// `PreferenceKey` measuring technique — used by `ExportSheetView` to size
/// its own presentation `.height(_:)` detent to its actual content instead
/// of a fixed guess (DESIGN_SPEC §4.5). `reduce` takes the max in case this
/// ever ends up applied at more than one level of a view tree.
private struct ContentHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = max(value, nextValue())
    }
}

/// Export sheet (DESIGN_SPEC §4.5): choose PDF (multi-page, searchable
/// text layer when OCR has run), JPG (one file per page), or one of three
/// Premium Office formats — DOCX/XLSX/PPTX (§5/§9) — then hand off to the
/// native share surface (§4.6). PDF can optionally be password-protected
/// (also Premium) via the row's trailing lock button; tapping the rest of
/// the row still exports unprotected, same as before that feature existed.
struct ExportSheetView: View {
    let document: DocumentModel
    let pendingSave: Bool
    @ObservedObject var premiumManager: PremiumManager
    var onFinish: () -> Void

    @Environment(\.theme) private var theme
    @State private var activeShare: ShareItem?
    @State private var isExporting = false
    /// Shown in the loading overlay while `isExporting`. `String(localized:)`
    /// here and at every reassignment below, not a plain literal — this is
    /// displayed via `Text(exportingMessage)`, a `Text(String)` call
    /// (verbatim, unlocalized) since `exportingMessage`'s type is `String`.
    @State private var exportingMessage = String(localized: "Preparing your file\u{2026}")
    @State private var showPasswordPrompt = false
    @State private var passwordInput = ""
    @State private var showExportFailed = false
    @State private var showPaywall = false
    @State private var showPasswordSuggestion = false
    @State private var showOfficePaywall = false
    /// The Office-format export deferred while `showOfficePaywall` is up —
    /// run once the user actually gets premium, so completing a trial or
    /// subscription proceeds straight into the export they originally
    /// tapped, rather than requiring a second tap.
    @State private var pendingOfficeExport: (() -> Void)?
    /// Measured natural height of this sheet's content (title/subtitle,
    /// all five format rows, and the dismiss button together) via
    /// `ContentHeightKey` below — drives `.presentationDetents` so the
    /// sheet is always exactly tall enough to show everything without
    /// clipping, rather than a fixed guess that a longer localized string
    /// (or a row added later) could overflow. 560 is just the pre-measurement
    /// fallback for the first frame, matching this sheet's old fixed height
    /// so there's no visible jump on the common case where that guess
    /// happened to be close.
    @State private var contentHeight: CGFloat = 560

    // `String(localized:)`, not plain literals — displayed via
    // `Text(subtitle)`/`Button(dismissLabel, ...)`, both verbatim `String`
    // overloads since these computed properties' type is `String`.
    private var subtitle: String {
        pendingSave
            ? String(localized: "Saved to Documents \u{00b7} choose a format to share")
            : String(localized: "Choose a format to share")
    }

    private var dismissLabel: String { pendingSave ? String(localized: "Close") : String(localized: "Cancel") }

    /// Cap on the computed detent height, so a device with unusually large
    /// Dynamic Type (or, in principle, more rows than fit any screen)
    /// still gets a valid on-screen sheet — the `ScrollView` wrapping
    /// everything below (not just the rows) is what makes the overflow
    /// past this cap still reachable rather than clipped.
    private var maxSheetHeight: CGFloat {
        UIScreen.main.bounds.height * 0.9
    }

    var body: some View {
        // The whole sheet's content — header, all five rows, and the
        // dismiss button — is one ScrollView so `contentHeight` (measured
        // below) reflects everything that needs to fit, and so the rare
        // case where it doesn't (see `maxSheetHeight`) still scrolls
        // instead of clipping off the bottom, the dismiss button included.
        ScrollView {
            VStack(spacing: 18) {
                VStack(spacing: 4) {
                    Text("Export document")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(theme.ink)
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundColor(theme.ink3)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.top, 6)

                VStack(spacing: 10) {
                    pdfOption
                    exportOption(badge: "JPG", title: "JPG images", subtitle: "One image per page") {
                        exportJPGs()
                    }
                    officeExportOption(badge: "DOC", title: "Word document", subtitle: "Recognized text, all pages") {
                        exportDocx()
                    }
                    officeExportOption(badge: "XLS", title: "Excel spreadsheet", subtitle: "One row per line of text") {
                        exportXlsx()
                    }
                    officeExportOption(badge: "PPT", title: "PowerPoint slides", subtitle: "One slide per page") {
                        exportPptx()
                    }
                }

                Button(dismissLabel, action: onFinish)
                    .font(.system(size: 15, weight: .medium))
                    .foregroundColor(theme.ink)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(RoundedRectangle(cornerRadius: 14).stroke(theme.line, lineWidth: 1))
            }
            .padding(.horizontal, 22)
            .padding(.top, 6)
            .padding(.bottom, 10)
            .background(
                GeometryReader { geo in
                    Color.clear.preference(key: ContentHeightKey.self, value: geo.size.height)
                }
            )
        }
        .onPreferenceChange(ContentHeightKey.self) { contentHeight = $0 }
        .presentationDetents([.height(min(contentHeight, maxSheetHeight))])
        .presentationDragIndicator(.visible)
        .sheet(item: $activeShare) { item in
            ShareSheet(items: item.urls, onDismiss: onFinish)
        }
        .sheet(isPresented: $showPaywall) {
            PaywallView(
                premiumManager: premiumManager,
                reason: String(localized: "Password-protecting PDFs is a Premium feature")
            ) { outcome in
                showPaywall = false
                switch outcome {
                case .trialStarted, .subscribed:
                    passwordInput = ""
                    showPasswordPrompt = true
                case .restored, .notRestored, .dismissed:
                    break
                }
            }
        }
        .alert("Protect PDF", isPresented: $showPasswordPrompt) {
            SecureField("Password", text: $passwordInput)
            // A blank password would silently export an unprotected PDF
            // from the "Protect PDF" prompt, so it isn't accepted;
            // "Export Without Password" is the explicit way to skip it.
            Button("Export") { exportPDF(password: passwordInput) }
                .disabled(passwordInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            Button("Cancel", role: .cancel) { passwordInput = "" }
        } message: {
            Text("Anyone opening this PDF will need this password.")
        }
        .alert("Couldn't export the file. Please try again.", isPresented: $showExportFailed) {
            Button("OK", role: .cancel) {}
        }
        .alert("Protect this PDF?", isPresented: $showPasswordSuggestion) {
            Button("Add Password") { showPaywall = true }
            Button("Export Without Password", role: .cancel) { exportPDF(password: nil) }
        } message: {
            Text("Add a password so only people who have it can open this file. Available with Premium.")
        }
        .sheet(isPresented: $showOfficePaywall) {
            PaywallView(
                premiumManager: premiumManager,
                reason: String(localized: "Office format export is a Premium feature")
            ) { outcome in
                showOfficePaywall = false
                switch outcome {
                case .trialStarted, .subscribed:
                    pendingOfficeExport?()
                case .restored:
                    if premiumManager.isPremium { pendingOfficeExport?() }
                case .notRestored, .dismissed:
                    break
                }
                pendingOfficeExport = nil
            }
        }
        .overlay {
            if isExporting {
                ZStack {
                    Color.black.opacity(0.15).ignoresSafeArea()
                    VStack(spacing: 12) {
                        ProgressView()
                        Text(exportingMessage)
                            .font(.system(size: 13))
                            .foregroundColor(theme.ink2)
                    }
                    .padding(20)
                    .frame(minWidth: 160)
                    .background(RoundedRectangle(cornerRadius: 14).fill(theme.surface))
                }
                .transition(.opacity)
            }
        }
    }

    /// The PDF row is its own layout (rather than reusing `exportOption`)
    /// since it has a second, independently-tappable lock button — the row
    /// uses `.onTapGesture` for "export unprotected" instead of wrapping the
    /// whole thing in a `Button`, so the nested lock `Button` isn't fighting
    /// an outer one for the same touch.
    private var pdfOption: some View {
        HStack(spacing: 13) {
            Text("PDF")
                .font(.system(size: 10, weight: .semibold))
                .foregroundColor(theme.accent)
                .frame(width: 34, height: 34)
                .background(RoundedRectangle(cornerRadius: 9).fill(theme.accentSoft))

            VStack(alignment: .leading, spacing: 2) {
                Text("PDF document")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundColor(theme.ink)
                Text("Searchable text, all pages")
                    .font(.system(size: 11))
                    .foregroundColor(theme.ink3)
            }
            Spacer()

            Button {
                if premiumManager.isPremium {
                    passwordInput = ""
                    showPasswordPrompt = true
                } else {
                    showPaywall = true
                }
            } label: {
                Image(systemName: "lock.fill")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(theme.ink2)
                    .frame(width: 30, height: 30)
                    .background(Circle().fill(theme.bg))
                    .overlay(alignment: .topTrailing) {
                        if !premiumManager.isPremium {
                            Text("PRO")
                                .font(.system(size: 7, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 4)
                                .padding(.vertical, 1.5)
                                .background(Capsule().fill(theme.accent))
                                .offset(x: 4, y: -2)
                        }
                    }
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 15)
        .background(RoundedRectangle(cornerRadius: 14).fill(theme.bg))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.line, lineWidth: 1))
        .contentShape(Rectangle())
        .onTapGesture {
            guard !isExporting else { return }
            if premiumManager.isPremium {
                exportPDF(password: nil)
            } else {
                showPasswordSuggestion = true
            }
        }
    }

    // `LocalizedStringKey`, not `String`, for all three — see
    // `EditTool.label`'s doc comment for why: it's what lets `Text(badge)`/
    // `Text(title)`/`Text(subtitle)` below auto-resolve through the String
    // Catalog for the literal call sites, with no need to wrap them
    // individually. `badge`'s literals ("JPG", "DOC", …) have no matching
    // catalog entry on purpose — a format code, not language content — so
    // it just displays verbatim, exactly as before.
    private func exportOption(badge: LocalizedStringKey, title: LocalizedStringKey, subtitle: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 13) {
                Text(badge)
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundColor(theme.accent)
                    .frame(width: 34, height: 34)
                    .background(RoundedRectangle(cornerRadius: 9).fill(theme.accentSoft))

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(theme.ink)
                    Text(subtitle)
                        .font(.system(size: 11))
                        .foregroundColor(theme.ink3)
                }
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 15)
            .background(RoundedRectangle(cornerRadius: 14).fill(theme.bg))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.line, lineWidth: 1))
        }
        .disabled(isExporting)
    }

    /// Like `exportOption`, but gated behind Premium with a **PRO** badge
    /// on the icon — used for the Office-format rows. Tapping it while not
    /// premium defers `action` and shows the paywall instead of running it.
    private func officeExportOption(badge: LocalizedStringKey, title: LocalizedStringKey, subtitle: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button {
            if premiumManager.isPremium {
                action()
            } else {
                pendingOfficeExport = action
                showOfficePaywall = true
            }
        } label: {
            HStack(spacing: 13) {
                Text(badge)
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundColor(theme.accent)
                    .frame(width: 34, height: 34)
                    .background(RoundedRectangle(cornerRadius: 9).fill(theme.accentSoft))
                    .overlay(alignment: .topTrailing) {
                        if !premiumManager.isPremium {
                            Text("PRO")
                                .font(.system(size: 7, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 4)
                                .padding(.vertical, 1.5)
                                .background(Capsule().fill(theme.accent))
                                .offset(x: 8, y: -6)
                        }
                    }

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(theme.ink)
                    Text(subtitle)
                        .font(.system(size: 11))
                        .foregroundColor(theme.ink3)
                }
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 15)
            .background(RoundedRectangle(cornerRadius: 14).fill(theme.bg))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(theme.line, lineWidth: 1))
        }
        .disabled(isExporting)
    }

    private func exportPDF(password: String?) {
        isExporting = true
        exportingMessage = String(localized: "Preparing your PDF\u{2026}")
        // `nil` only for an explicitly unprotected export; a protected one
        // keeps its (trimmed) password even if that leaves it empty, so
        // `makePDF` rejects it instead of quietly dropping protection.
        let effectivePassword = password?.trimmingCharacters(in: .whitespacesAndNewlines)
        Task {
            let url = try? PDFExportService.makePDF(for: document, password: effectivePassword)
            await MainActor.run {
                isExporting = false
                passwordInput = ""
                if let url {
                    activeShare = ShareItem(urls: [url])
                } else {
                    showExportFailed = true
                }
            }
        }
    }

    private func exportJPGs() {
        isExporting = true
        exportingMessage = String(localized: "Preparing your images\u{2026}")
        Task {
            let urls = JPGExportService.makeJPGs(for: document)
            await MainActor.run {
                isExporting = false
                activeShare = ShareItem(urls: urls)
            }
        }
    }

    private func exportDocx() {
        isExporting = true
        exportingMessage = String(localized: "Preparing your Word document\u{2026}")
        Task {
            let url = await DocxExportService.makeDocx(for: document)
            await MainActor.run {
                isExporting = false
                activeShare = ShareItem(urls: [url])
            }
        }
    }

    private func exportXlsx() {
        isExporting = true
        exportingMessage = String(localized: "Preparing your Excel spreadsheet\u{2026}")
        Task {
            let url = await XlsxExportService.makeXlsx(for: document)
            await MainActor.run {
                isExporting = false
                activeShare = ShareItem(urls: [url])
            }
        }
    }

    private func exportPptx() {
        isExporting = true
        exportingMessage = String(localized: "Preparing your PowerPoint slides\u{2026}")
        Task {
            let url = PptxExportService.makePptx(for: document)
            await MainActor.run {
                isExporting = false
                activeShare = ShareItem(urls: [url])
            }
        }
    }
}
