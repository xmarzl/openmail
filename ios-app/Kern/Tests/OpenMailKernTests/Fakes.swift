import Foundation
import XCTest
@testable import OpenMailKern

/// Schein-Transport nach Pfad. Unbekannte Pfade liefern 404. Zeichnet alle Anfragen auf.
final class FakeTransport: HTTPTransport, @unchecked Sendable {
    static let base = URL(string: "http://127.0.0.1:18480/")!
    private let lock = NSLock()
    private var routes: [String: (HTTPRequest) -> HTTPResponse] = [:]
    private var _seen: [HTTPRequest] = []

    var seen: [HTTPRequest] {
        lock.lock(); defer { lock.unlock() }
        return _seen
    }

    func on(_ path: String, _ handler: @escaping (HTTPRequest) -> HTTPResponse) {
        lock.lock(); defer { lock.unlock() }
        routes[path] = handler
    }

    func send(_ request: HTTPRequest) async throws -> HTTPResponse {
        await Task.yield()
        return handle(request)
    }

    private func handle(_ request: HTTPRequest) -> HTTPResponse {
        lock.lock()
        _seen.append(request)
        let handler = routes[request.url.path]
        lock.unlock()
        return handler?(request) ?? HTTPResponse(status: 404)
    }

    func count(_ path: String) -> Int { seen.filter { $0.url.path == path }.count }
    func last(_ path: String) -> HTTPRequest? { seen.last { $0.url.path == path } }

    func discovery() {
        let b = FakeTransport.base.absoluteString
        on("/.well-known/oauth-authorization-server") { _ in
            HTTPResponse(json: "{\"registration_endpoint\":\"\(b)auth/register\",\"device_authorization_endpoint\":\"\(b)auth/device\",\"token_endpoint\":\"\(b)auth/token\"}")
        }
    }
}

final class FixedTokens: TokenSource, @unchecked Sendable {
    private let lock = NSLock()
    private var current: String
    private let failOnRefresh: Bool
    private var _refreshes = 0

    init(current: String = "tok1", failOnRefresh: Bool = false) {
        self.current = current
        self.failOnRefresh = failOnRefresh
    }

    var refreshes: Int {
        lock.lock(); defer { lock.unlock() }
        return _refreshes
    }

    func token(stale: String?) async throws -> String {
        try next(stale)
    }

    private func next(_ stale: String?) throws -> String {
        lock.lock(); defer { lock.unlock() }
        if stale == nil || stale != current { return current }
        if failOnRefresh { throw SessionRevokedError() }
        _refreshes += 1
        current = "tok\(_refreshes + 1)"
        return current
    }
}

final class Box<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: T
    init(_ value: T) { _value = value }
    var value: T {
        get { lock.lock(); defer { lock.unlock() }; return _value }
        set { lock.lock(); _value = newValue; lock.unlock() }
    }
    func update(_ f: (inout T) -> Void) {
        lock.lock(); f(&_value); lock.unlock()
    }
}

let cleartextPolicy = ServerPolicy(allowCleartext: true)
let releasePolicy = ServerPolicy(allowCleartext: false)

func assertThrows<E: Error>(_ type: E.Type, file: StaticString = #filePath, line: UInt = #line, _ body: () async throws -> Void) async -> E? {
    do {
        try await body()
        XCTFail("kein Fehler, erwartet \(type)", file: file, line: line)
        return nil
    } catch let e as E {
        return e
    } catch {
        XCTFail("falscher Fehler: \(error)", file: file, line: line)
        return nil
    }
}

/// Methodenaufrufe einer JMAP-Anfrage: Name und Argumente.
func methodCalls(_ r: HTTPRequest) -> [(String, [String: Any])] {
    let body = (try? JSONSerialization.jsonObject(with: r.body ?? Data())) as? [String: Any]
    return (body?["methodCalls"] as? [[Any]] ?? []).map { ($0[0] as? String ?? "", $0[1] as? [String: Any] ?? [:]) }
}

/// Kompakte JSON-Form mit sortierten Schlüsseln, zum Vergleichen.
func compact(_ value: Any?) -> String {
    guard let value else { return "nil" }
    if value is NSNull { return "null" }
    if let s = value as? String { return "\"\(s)\"" }
    if let a = value as? [Any] { return "[" + a.map { compact($0) }.joined(separator: ",") + "]" }
    if let o = value as? [String: Any] { return "{" + o.keys.sorted().map { "\"\($0)\":" + compact(o[$0]) }.joined(separator: ",") + "}" }
    if let n = value as? NSNumber {
        if String(cString: n.objCType) == "c" { return n.boolValue ? "true" : "false" }
        return "\(n)"
    }
    return "\(value)"
}
