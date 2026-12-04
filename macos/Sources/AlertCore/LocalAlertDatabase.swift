import Foundation
import SQLite3

final class LocalAlertDatabase {
    enum Value {
        case text(String), int(Int64), data(Data)
    }

    private let db: OpaquePointer
    private static let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

    init(url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        var opened: OpaquePointer?
        guard sqlite3_open_v2(url.path, &opened, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE, nil) == SQLITE_OK,
              let opened else {
            if let opened { sqlite3_close(opened) }
            throw CocoaError(.fileReadUnknown)
        }
        do {
            try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path)
            sqlite3_busy_timeout(opened, 1500)
            let result = sqlite3_exec(opened, "PRAGMA journal_mode=WAL", nil, nil, nil)
            guard result == SQLITE_OK else { throw DatabaseError(code: result) }
        } catch {
            sqlite3_close(opened)
            throw error
        }
        self.db = opened
    }

    deinit { sqlite3_close(db) }

    private struct DatabaseError: Error { let code: Int32 }

    func exec(_ sql: String) throws {
        let code = sqlite3_exec(db, sql, nil, nil, nil)
        guard code == SQLITE_OK else { throw DatabaseError(code: code) }
    }

    func transaction<T>(_ body: () throws -> T) throws -> T {
        try exec("BEGIN IMMEDIATE")
        do {
            let result = try body()
            try exec("COMMIT")
            return result
        } catch {
            try? exec("ROLLBACK")
            throw error
        }
    }

    @discardableResult
    func write(_ sql: String, _ values: [Value] = []) throws -> Int {
        try withStatement(sql, values) { stmt in
            let code = sqlite3_step(stmt)
            guard code == SQLITE_DONE else { throw DatabaseError(code: code) }
            return Int(sqlite3_changes(db))
        }
    }

    func rows<T>(_ sql: String, _ values: [Value] = [], _ decode: (OpaquePointer) throws -> T) throws -> [T] {
        try withStatement(sql, values) { stmt in
            var rows: [T] = []
            while true {
                let code = sqlite3_step(stmt)
                if code == SQLITE_DONE { return rows }
                guard code == SQLITE_ROW else { throw DatabaseError(code: code) }
                rows.append(try decode(stmt))
            }
        }
    }

    static func blob(_ stmt: OpaquePointer, column: Int32 = 0) -> Data {
        guard let base = sqlite3_column_blob(stmt, column) else { return Data() }
        return Data(bytes: base, count: Int(sqlite3_column_bytes(stmt, column)))
    }

    private func withStatement<T>(_ sql: String, _ values: [Value], _ body: (OpaquePointer) throws -> T) throws -> T {
        var statement: OpaquePointer?
        let prepared = sqlite3_prepare_v2(db, sql, -1, &statement, nil)
        guard prepared == SQLITE_OK, let statement else { throw DatabaseError(code: prepared) }
        defer { sqlite3_finalize(statement) }
        for (offset, value) in values.enumerated() {
            let index = Int32(offset + 1)
            let code: Int32
            switch value {
            case .text(let text):
                code = text.withCString { sqlite3_bind_text(statement, index, $0, -1, Self.transient) }
            case .int(let number):
                code = sqlite3_bind_int64(statement, index, number)
            case .data(let data):
                code = data.withUnsafeBytes { sqlite3_bind_blob(statement, index, $0.baseAddress, Int32(data.count), Self.transient) }
            }
            guard code == SQLITE_OK else { throw DatabaseError(code: code) }
        }
        return try body(statement)
    }
}
