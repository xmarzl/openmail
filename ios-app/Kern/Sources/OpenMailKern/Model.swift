import Foundation

public struct Address: Hashable, Sendable {
    public let name: String?
    public let email: String

    public init(_ name: String?, _ email: String) {
        self.name = name
        self.email = email
    }

    private var hasName: Bool { !(name ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    public func display() -> String { hasName ? name! : email }
    public func full() -> String { hasName ? "\(name!) <\(email)>" : email }
}

public struct Mailbox: Hashable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let role: String?
    public let parentId: String?
    public let total: Int
    public let unread: Int
    public let sortOrder: Int

    public init(id: String, name: String, role: String?, parentId: String?, total: Int, unread: Int, sortOrder: Int) {
        self.id = id
        self.name = name
        self.role = role
        self.parentId = parentId
        self.total = total
        self.unread = unread
        self.sortOrder = sortOrder
    }
}

public struct EmailSummary: Hashable, Identifiable, Sendable {
    public let id: String
    public let subject: String
    public let from: [Address]
    public let receivedAt: String
    public let preview: String
    public var seen: Bool
    public let hasAttachment: Bool
    public let mailboxIds: Set<String>

    public init(id: String, subject: String, from: [Address], receivedAt: String, preview: String, seen: Bool, hasAttachment: Bool, mailboxIds: Set<String>) {
        self.id = id
        self.subject = subject
        self.from = from
        self.receivedAt = receivedAt
        self.preview = preview
        self.seen = seen
        self.hasAttachment = hasAttachment
        self.mailboxIds = mailboxIds
    }
}

public struct EmailPage: Equatable, Sendable {
    public let items: [EmailSummary]
    public let total: Int
    public let position: Int
}

public struct Attachment: Hashable, Sendable {
    public let blobId: String
    public let name: String
    public let type: String
    public let size: Int

    public init(blobId: String, name: String, type: String, size: Int) {
        self.blobId = blobId
        self.name = name
        self.type = type
        self.size = size
    }
}

public struct EmailDetail: Hashable, Identifiable, Sendable {
    public let id: String
    public let subject: String
    public let from: [Address]
    public let replyTo: [Address]
    public let to: [Address]
    public let cc: [Address]
    public let receivedAt: String
    public let messageId: String?
    public let references: [String]
    public var seen: Bool
    public let mailboxIds: Set<String>
    /// Klartext-Teil, falls die Mail einen hat.
    public let text: String?
    /// HTML-Teil, falls die Mail einen hat. Wird nur ohne JavaScript und ohne Netzzugriff angezeigt.
    public let html: String?
    public let attachments: [Attachment]

    public init(id: String, subject: String, from: [Address], replyTo: [Address], to: [Address], cc: [Address], receivedAt: String,
                messageId: String?, references: [String], seen: Bool, mailboxIds: Set<String>, text: String?, html: String?, attachments: [Attachment]) {
        self.id = id
        self.subject = subject
        self.from = from
        self.replyTo = replyTo
        self.to = to
        self.cc = cc
        self.receivedAt = receivedAt
        self.messageId = messageId
        self.references = references
        self.seen = seen
        self.mailboxIds = mailboxIds
        self.text = text
        self.html = html
        self.attachments = attachments
    }
}

public struct OutgoingMail: Equatable, Sendable {
    public var to: [Address]
    public var cc: [Address]
    public var subject: String
    public var body: String
    public var inReplyTo: String?
    public var references: [String]

    public init(to: [Address], cc: [Address] = [], subject: String, body: String, inReplyTo: String? = nil, references: [String] = []) {
        self.to = to
        self.cc = cc
        self.subject = subject
        self.body = body
        self.inReplyTo = inReplyTo
        self.references = references
    }
}

public struct JmapAccount: Hashable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let isPersonal: Bool
    public let isReadOnly: Bool

    public init(id: String, name: String, isPersonal: Bool, isReadOnly: Bool) {
        self.id = id
        self.name = name
        self.isPersonal = isPersonal
        self.isReadOnly = isReadOnly
    }
}

public struct JmapSession: Equatable, Sendable {
    public let apiUrl: URL
    public let downloadUrl: String
    public let uploadUrl: String
    public let accountId: String
    public let username: String
    public let accounts: [JmapAccount]
    /// Fähigkeiten des Servers (Schlüssel von `capabilities` der Sitzung).
    public let capabilities: Set<String>
    /// Grenzen aus `urn:ietf:params:jmap:core`. Nil = Server nennt keine.
    public let maxCallsInRequest: Int?
    public let maxObjectsInSet: Int?
}

/// Ungelesene Mail eines Kontos (für Benachrichtigungen und die Sammelansicht).
public struct UnreadMail: Hashable, Identifiable, Sendable {
    public let accountId: String
    public let accountName: String
    public let mail: EmailSummary
    public var id: String { accountId + "/" + mail.id }

    public init(accountId: String, accountName: String, mail: EmailSummary) {
        self.accountId = accountId
        self.accountName = accountName
        self.mail = mail
    }
}

/// Speichernutzung des Kontos in Bytes. `limitBytes` nil = unbegrenzt oder unbekannt.
public struct QuotaInfo: Equatable, Sendable {
    public let usedBytes: Int
    public let limitBytes: Int?

    public init(usedBytes: Int, limitBytes: Int?) {
        self.usedBytes = usedBytes
        self.limitBytes = limitBytes
    }
}

/// Ergebnis von `JmapClient.scanUnread`: `checked` enthält nur Konten, die der Server fehlerfrei beantwortet hat.
public struct UnreadScan: Equatable, Sendable {
    public let mails: [UnreadMail]
    public let checked: Set<String>
}
