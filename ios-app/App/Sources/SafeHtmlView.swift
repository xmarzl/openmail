import SwiftUI
import WebKit
import OpenMailKern

/// Gehärtete Ansicht für HTML-Mails. Vier Sperren, jede für sich:
/// 1. JavaScript der Seite ist aus (`allowsContentJavaScript = false`).
/// 2. Eine Inhaltsregel (`WKContentRuleList`) blockt jeden Abruf außer eingebetteten `data:`-Bildern.
///    Ohne die Regel wird nichts geladen (die Ansicht bleibt leer und meldet das).
/// 3. Die Richtlinie im Dokument (`safeHtmlDocument`, CSP `default-src 'none'`) verbietet Netz, Skripte und Formulare.
/// 4. Die Ansicht navigiert nie: Jeder Link-Tipp wird abgebrochen und nur als Ziel an die Link-Karte gemeldet.
/// Dazu: flüchtiger Datenspeicher (keine Cookies, kein Cache), keine Link-Vorschau, keine Datenerkennung, keine neuen Fenster.
struct SafeHtmlView: UIViewRepresentable {
    let html: String
    let dark: Bool
    let onHeight: (CGFloat) -> Void
    let onLink: (String) -> Void
    let onUnavailable: () -> Void

    static let blockRules = """
    [{"trigger":{"url-filter":".*"},"action":{"type":"block"}},
     {"trigger":{"url-filter":"^data:"},"action":{"type":"ignore-previous-rules"}},
     {"trigger":{"url-filter":"^about:"},"action":{"type":"ignore-previous-rules"}}]
    """

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.dataDetectorTypes = []
        config.mediaTypesRequiringUserActionForPlayback = .all
        config.allowsAirPlayForMediaPlayback = false
        config.allowsPictureInPictureMediaPlayback = false
        let view = WKWebView(frame: .zero, configuration: config)
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.backgroundColor = .clear
        view.scrollView.isScrollEnabled = false
        view.scrollView.bounces = false
        view.allowsLinkPreview = false
        view.allowsBackForwardNavigationGestures = false
        context.coordinator.observe(view)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {
        context.coordinator.parent = self
        let key = (dark ? "d" : "l") + html
        guard context.coordinator.loadedKey != key else { return }
        context.coordinator.loadedKey = key
        context.coordinator.load(view, safeHtmlDocument(html, dark: dark))
    }

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        coordinator.stop()
        view.stopLoading()
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        var parent: SafeHtmlView
        var loadedKey: String?
        private var observation: NSKeyValueObservation?
        private var rulesInstalled = false
        private var lastHeight: CGFloat = 0

        init(_ parent: SafeHtmlView) {
            self.parent = parent
        }

        /// Die Höhe folgt dem Inhalt. Ohne JavaScript: über die Größe des Rollbereichs.
        func observe(_ view: WKWebView) {
            observation = view.scrollView.observe(\.contentSize, options: [.new]) { [weak self] scroll, _ in
                let height = scroll.contentSize.height
                DispatchQueue.main.async {
                    guard let self, abs(height - self.lastHeight) > 0.5 else { return }
                    self.lastHeight = height
                    self.parent.onHeight(height)
                }
            }
        }

        func stop() {
            observation = nil
        }

        /// Lädt das Dokument erst, wenn die Sperr-Regel in der Ansicht sitzt.
        func load(_ view: WKWebView, _ document: String) {
            if rulesInstalled {
                view.loadHTMLString(document, baseURL: nil)
                return
            }
            WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "openmail-kein-netz", encodedContentRuleList: SafeHtmlView.blockRules) { [weak self, weak view] list, _ in
                DispatchQueue.main.async {
                    guard let self, let view else { return }
                    guard let list else {
                        self.parent.onUnavailable()
                        return
                    }
                    view.configuration.userContentController.add(list)
                    self.rulesInstalled = true
                    view.loadHTMLString(document, baseURL: nil)
                }
            }
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = navigationAction.request.url
            // Erlaubt ist nur das eigene Dokument (loadHTMLString ohne Basisadresse).
            if navigationAction.navigationType == .other, navigationAction.targetFrame?.isMainFrame == true, url?.absoluteString == "about:blank" {
                decisionHandler(.allow)
                return
            }
            decisionHandler(.cancel)
            // Nur ein Tipp des Nutzers auf einen Link wird gemeldet. Die Karte zeigt das Ziel, erst „Öffnen“ verlässt die App.
            if navigationAction.navigationType == .linkActivated, let url {
                parent.onLink(url.absoluteString)
            }
        }

        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction,
                     windowFeatures: WKWindowFeatures) -> WKWebView? {
            nil
        }

        func webView(_ webView: WKWebView, contextMenuConfigurationForElement elementInfo: WKContextMenuElementInfo,
                     completionHandler: @escaping (UIContextMenuConfiguration?) -> Void) {
            completionHandler(nil)
        }
    }
}
