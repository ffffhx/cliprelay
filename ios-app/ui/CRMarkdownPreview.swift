// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

private enum CRMarkdownBlock: Identifiable {
    case heading(id: Int, level: Int, text: String)
    case code(id: Int, language: String?, code: String)
    case quote(id: Int, text: String)
    case bullet(id: Int, marker: String, text: String)
    case divider(id: Int)
    case paragraph(id: Int, text: String)

    var id: Int {
        switch self {
        case .heading(let id, _, _),
             .code(let id, _, _),
             .quote(let id, _),
             .bullet(let id, _, _),
             .divider(let id),
             .paragraph(let id, _):
            return id
        }
    }
}

private func parseMarkdownBlocks(_ source: String) -> [CRMarkdownBlock] {
    let normalized = source
        .replacingOccurrences(of: "\r\n", with: "\n")
        .replacingOccurrences(of: "\r", with: "\n")
    let lines = normalized.components(separatedBy: "\n")
    var blocks: [CRMarkdownBlock] = []
    var index = 0
    var nextID = 0

    func emit(_ block: CRMarkdownBlock) {
        blocks.append(block)
        nextID += 1
    }

    while index < lines.count {
        let line = lines[index]
        let trimmed = line.trimmingCharacters(in: .whitespaces)

        if trimmed.isEmpty {
            index += 1
            continue
        }

        // Fenced code block
        if trimmed.hasPrefix("```") {
            let lang = String(trimmed.dropFirst(3)).trimmingCharacters(in: .whitespaces)
            index += 1
            var codeLines: [String] = []
            while index < lines.count {
                if lines[index].trimmingCharacters(in: .whitespaces).hasPrefix("```") {
                    index += 1
                    break
                }
                codeLines.append(lines[index])
                index += 1
            }
            emit(.code(id: nextID, language: lang.isEmpty ? nil : lang, code: codeLines.joined(separator: "\n")))
            continue
        }

        // Horizontal rule
        if trimmed == "---" || trimmed == "***" || trimmed == "___" {
            emit(.divider(id: nextID))
            index += 1
            continue
        }

        // Heading
        if trimmed.hasPrefix("#") {
            let hashes = trimmed.prefix { $0 == "#" }
            if hashes.count <= 6 {
                let rest = trimmed.dropFirst(hashes.count)
                if rest.first == " " || rest.isEmpty {
                    let headingText = String(rest).trimmingCharacters(in: .whitespaces)
                    emit(.heading(id: nextID, level: hashes.count, text: headingText))
                    index += 1
                    continue
                }
            }
        }

        // Blockquote
        if trimmed.hasPrefix(">") {
            var quoteLines: [String] = []
            while index < lines.count {
                let candidate = lines[index].trimmingCharacters(in: .whitespaces)
                guard candidate.hasPrefix(">") else { break }
                let stripped = String(candidate.dropFirst()).trimmingCharacters(in: .whitespaces)
                quoteLines.append(stripped)
                index += 1
            }
            emit(.quote(id: nextID, text: quoteLines.joined(separator: "\n")))
            continue
        }

        // Unordered bullet
        if trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("• ") {
            emit(.bullet(id: nextID, marker: "•", text: String(trimmed.dropFirst(2))))
            index += 1
            continue
        }

        // Ordered bullet ("1. ...")
        if let dotIndex = trimmed.firstIndex(of: "."),
           dotIndex > trimmed.startIndex,
           trimmed[..<dotIndex].allSatisfy(\.isNumber) {
            let afterDot = trimmed.index(after: dotIndex)
            if afterDot < trimmed.endIndex, trimmed[afterDot] == " " {
                let marker = String(trimmed[...dotIndex])
                let text = String(trimmed[trimmed.index(after: afterDot)...])
                emit(.bullet(id: nextID, marker: marker, text: text))
                index += 1
                continue
            }
        }

        // Paragraph (group consecutive plain lines)
        var paraLines: [String] = [line]
        index += 1
        while index < lines.count {
            let nextTrim = lines[index].trimmingCharacters(in: .whitespaces)
            if nextTrim.isEmpty ||
                nextTrim.hasPrefix("```") ||
                nextTrim.hasPrefix("#") ||
                nextTrim.hasPrefix(">") ||
                nextTrim.hasPrefix("- ") ||
                nextTrim.hasPrefix("* ") ||
                nextTrim == "---" {
                break
            }
            paraLines.append(lines[index])
            index += 1
        }
        emit(.paragraph(id: nextID, text: paraLines.joined(separator: "\n")))
    }

    return blocks
}

struct CRMarkdownPreview: View {
    let text: String
    let fontSize: CGFloat
    let palette: CRPreviewPalette

    private var blocks: [CRMarkdownBlock] {
        parseMarkdownBlocks(text)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ForEach(blocks) { block in
                switch block {
                case .heading(_, let level, let content):
                    inlineMarkdownText(content)
                        .font(.system(size: headingSize(level), weight: .bold))
                        .foregroundColor(palette.text)
                        .padding(.top, level <= 2 ? 6 : 2)

                case .code(_, let language, let code):
                    CRMarkdownCodeBlock(code: code, language: language, fontSize: fontSize, palette: palette)

                case .quote(_, let content):
                    HStack(alignment: .top, spacing: 12) {
                        RoundedRectangle(cornerRadius: 2)
                            .fill(palette.accent)
                            .frame(width: 3)
                        inlineMarkdownText(content)
                            .font(.system(size: fontSize))
                            .foregroundColor(palette.secondary)
                            .lineSpacing(5)
                    }
                    .padding(.vertical, 6)
                    .padding(.horizontal, 12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.surface.opacity(0.65))
                    )

                case .bullet(_, let marker, let content):
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(marker)
                            .font(.system(size: fontSize, weight: .semibold, design: .rounded))
                            .foregroundColor(palette.accent)
                        inlineMarkdownText(content)
                            .font(.system(size: fontSize))
                            .foregroundColor(palette.text)
                            .lineSpacing(5)
                    }
                    .padding(.leading, 4)

                case .divider:
                    Rectangle()
                        .fill(palette.divider.opacity(0.55))
                        .frame(height: 1)
                        .padding(.vertical, 4)

                case .paragraph(_, let content):
                    inlineMarkdownText(content)
                        .font(.system(size: fontSize))
                        .foregroundColor(palette.text)
                        .lineSpacing(6)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .textSelection(.enabled)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func headingSize(_ level: Int) -> CGFloat {
        switch level {
        case 1: return fontSize * 1.55
        case 2: return fontSize * 1.32
        case 3: return fontSize * 1.16
        default: return fontSize * 1.05
        }
    }

    private func inlineMarkdownText(_ raw: String) -> Text {
        let options = AttributedString.MarkdownParsingOptions(
            interpretedSyntax: .inlineOnlyPreservingWhitespace
        )
        if var attributed = try? AttributedString(markdown: raw, options: options) {
            for run in attributed.runs {
                if run.link != nil {
                    attributed[run.range].foregroundColor = palette.link
                    attributed[run.range].underlineStyle = .single
                }
            }
            return Text(attributed)
        }
        return Text(raw)
    }
}

private struct CRMarkdownCodeBlock: View {
    let code: String
    let language: String?
    let fontSize: CGFloat
    let palette: CRPreviewPalette

    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text((language?.isEmpty == false ? language! : "CODE").uppercased())
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundColor(palette.secondary)
                Spacer()
                Button {
                    UIPasteboard.general.string = code
                    copied = true
                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
                        copied = false
                    }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                            .font(.system(size: 11, weight: .semibold))
                        Text(copied ? "已复制" : "复制代码")
                            .font(.system(size: 12, weight: .medium))
                    }
                    .foregroundColor(palette.link)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(palette.surface.opacity(0.6))

            ScrollView(.horizontal, showsIndicators: true) {
                Text(code)
                    .font(.system(size: max(12, fontSize * 0.88), design: .monospaced))
                    .foregroundColor(palette.text)
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .background(palette.codeBg)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.divider.opacity(0.4), lineWidth: 0.75)
        )
    }
}
