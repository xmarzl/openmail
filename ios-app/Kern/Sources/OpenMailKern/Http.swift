import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

public struct HTTPRequest: Sendable {
    public var method: String
    public var url: URL
    public var headers: [String: String]
    public var body: Data?
    /// Obergrenze für den Antwortkörper in Bytes. Mehr bricht mit `ServerError` ab.
    public var maxBytes: Int

    public init(method: String = "GET", url: URL, headers: [String: String] = [:], body: Data? = nil, maxBytes: Int = HTTPRequest.defaultMaxBytes) {
        self.method = method
        self.url = url
        self.headers = headers
        self.body = body
        self.maxBytes = maxBytes
    }

    /// Antworten der Protokolle (JSON) sind klein. 16 MB ist reichlich.
    public static let defaultMaxBytes = 16 * 1024 * 1024

    public var bodyText: String { body.flatMap { String(data: $0, encoding: .utf8) } ?? "" }

    static func json(_ url: URL, _ object: Any) throws -> HTTPRequest {
        let data = try JSONSerialization.data(withJSONObject: object)
        return HTTPRequest(method: "POST", url: url, headers: ["Content-Type": "application/json"], body: data)
    }

    static func form(_ url: URL, _ fields: [(String, String)]) -> HTTPRequest {
        let text = fields.map { formEncode($0.0) + "=" + formEncode($0.1) }.joined(separator: "&")
        return HTTPRequest(method: "POST", url: url, headers: ["Content-Type": "application/x-www-form-urlencoded"], body: Data(text.utf8))
    }
}

public struct HTTPResponse: Sendable {
    public var status: Int
    public var body: Data

    public init(status: Int, body: Data = Data()) {
        self.status = status
        self.body = body
    }

    public init(status: Int = 200, json: String) {
        self.init(status: status, body: Data(json.utf8))
    }
}

/// Der Netz-Zugang des Kerns. Die App nutzt `URLSessionTransport`, Tests und der Demo-Modus einen Schein-Transport.
public protocol HTTPTransport: Sendable {
    func send(_ request: HTTPRequest) async throws -> HTTPResponse
}

private let unreserved = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")

/// Prozent-Kodierung für Formularfelder und Pfadteile: alles außer Buchstaben, Ziffern und `-._~`.
func formEncode(_ s: String) -> String {
    s.addingPercentEncoding(withAllowedCharacters: unreserved) ?? ""
}

/// Netz über `URLSession`. Systemvertrauen für Zertifikate, kein eigenes Vertrauen, kein Pinning.
/// Weiterleitungen nur zum selben Ursprung (Schema, Host, Port), damit das Bearer-Token nie woanders landet.
public final class URLSessionTransport: NSObject, HTTPTransport, URLSessionDataDelegate, @unchecked Sendable {
    private final class Pending {
        var data = Data()
        var status = 0
        let limit: Int
        var tooLarge = false
        let done: CheckedContinuation<HTTPResponse, Error>
        init(limit: Int, done: CheckedContinuation<HTTPResponse, Error>) {
            self.limit = limit
            self.done = done
        }
    }

    private let lock = NSLock()
    private var pending: [Int: Pending] = [:]
    private var session: URLSession!

    public override init() {
        super.init()
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 60
        config.timeoutIntervalForResource = 120
        // Der Mailserver erlaubt 4 gleichzeitige Anfragen. Mehr gibt es nie.
        config.httpMaximumConnectionsPerHost = 4
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }

    public func send(_ request: HTTPRequest) async throws -> HTTPResponse {
        var r = URLRequest(url: request.url)
        r.httpMethod = request.method
        r.httpBody = request.body
        for (name, value) in request.headers { r.setValue(value, forHTTPHeaderField: name) }
        let task = session.dataTask(with: r)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<HTTPResponse, Error>) in
                lock.lock()
                pending[task.taskIdentifier] = Pending(limit: request.maxBytes, done: cont)
                lock.unlock()
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    private func entry(_ task: URLSessionTask) -> Pending? {
        lock.lock()
        defer { lock.unlock() }
        return pending[task.taskIdentifier]
    }

    public func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                           completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        entry(dataTask)?.status = (response as? HTTPURLResponse)?.statusCode ?? 0
        completionHandler(.allow)
    }

    public func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard let p = entry(dataTask) else { return }
        if p.data.count + data.count > p.limit {
            p.tooLarge = true
            p.data = Data()
            dataTask.cancel()
        } else {
            p.data.append(data)
        }
    }

    public func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                           newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let from = task.originalRequest?.url
        let to = request.url
        let same = from != nil && to != nil && from?.scheme == to?.scheme && from?.host == to?.host && from?.port == to?.port
        completionHandler(same ? request : nil)
    }

    public func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        lock.lock()
        let p = pending.removeValue(forKey: task.taskIdentifier)
        lock.unlock()
        guard let p else { return }
        if p.tooLarge {
            p.done.resume(throwing: ServerError("Antwort zu groß"))
        } else if let error {
            if (error as? URLError)?.code == .cancelled {
                p.done.resume(throwing: CancellationError())
            } else {
                // Nur die Fehlerart. Nie URL oder Inhalt, damit nichts Sensibles in einer Meldung landet.
                let code = (error as? URLError)?.code.rawValue ?? (error as NSError).code
                p.done.resume(throwing: NetworkError("Server nicht erreichbar (Fehler \(code))"))
            }
        } else {
            p.done.resume(returning: HTTPResponse(status: p.status, body: p.data))
        }
    }
}

// --- JSON-Hilfen -------------------------------------------------------------------------------------------------

typealias JSONObject = [String: Any]

extension Dictionary where Key == String, Value == Any {
    /// Nur echte Zeichenketten, keine Zahlen.
    func str(_ name: String) -> String? { self[name] as? String }
    func int(_ name: String) -> Int? {
        guard let v = self[name], !(v is String), !(v is NSNull) else { return nil }
        if let i = v as? Int { return i }
        if let d = v as? Double, d.rounded() == d, abs(d) < 9e15 { return Int(d) }
        return nil
    }
    func bool(_ name: String) -> Bool? {
        guard let v = self[name], !(v is String), !(v is NSNull) else { return nil }
        return v as? Bool
    }
    func obj(_ name: String) -> JSONObject? { self[name] as? JSONObject }
    func arr(_ name: String) -> [Any] { self[name] as? [Any] ?? [] }
}

func parseJSONObject(_ data: Data) -> JSONObject? {
    (try? JSONSerialization.jsonObject(with: data)) as? JSONObject
}
