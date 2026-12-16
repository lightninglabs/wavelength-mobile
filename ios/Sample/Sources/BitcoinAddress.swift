import CryptoKit
import Foundation
import WalletKit

/// Result of checking a typed or pasted on-chain destination before Review.
enum BitcoinAddressCheck: Equatable {
    case valid
    /// A well-formed address for a different Bitcoin network.
    case otherNetwork(address: String, wallet: String)
    case invalid

    var message: String? {
        switch self {
        case .valid:
            return nil
        case .otherNetwork(let address, let wallet):
            return "This is a \(address) address, but this wallet uses \(wallet)."
        case .invalid:
            return "This isn’t a valid Bitcoin address or Lightning invoice."
        }
    }
}

/// Local checksum and network check for Bitcoin addresses (Base58Check,
/// BIP-173 bech32 and BIP-350 bech32m). The wallet still validates the
/// address when it prepares the payment; this only gives inline feedback.
enum BitcoinAddress {
    static func check(_ address: String, network: WalletNetwork) -> BitcoinAddressCheck {
        guard let decoded = decode(address) else { return .invalid }
        let expected = Family(network)
        // Base58 addresses can't tell Regtest from Testnet, so accept either there.
        if decoded.family == expected || (expected == .regtest && decoded.family == .test && !decoded.segwit) {
            return .valid
        }
        return .otherNetwork(address: decoded.family.title, wallet: network.title)
    }

    enum Family: Equatable {
        case mainnet, test, regtest

        init(_ network: WalletNetwork) {
            switch network {
            case .mainnet: self = .mainnet
            case .signet, .testnet: self = .test
            case .regtest: self = .regtest
            }
        }

        var title: String {
            switch self {
            case .mainnet: return "Mainnet"
            case .test: return "Testnet or Signet"
            case .regtest: return "Regtest"
            }
        }
    }

    /// Returns the network family of a valid address. Regtest Base58
    /// addresses share Testnet's version bytes, so they decode as `.test`.
    static func decode(_ address: String) -> (family: Family, segwit: Bool)? {
        if let family = segwitFamily(address) { return (family, true) }
        if let family = base58Family(address) { return (family, false) }
        return nil
    }

    // MARK: - Base58Check

    private static let base58Alphabet = Array("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz")

    private static func base58Family(_ address: String) -> Family? {
        guard (25...35).contains(address.count) else { return nil }
        var bytes: [UInt8] = []
        for character in address {
            guard let digit = base58Alphabet.firstIndex(of: character) else { return nil }
            var carry = digit
            for index in bytes.indices.reversed() {
                carry += Int(bytes[index]) * 58
                bytes[index] = UInt8(carry & 0xff)
                carry >>= 8
            }
            while carry > 0 {
                bytes.insert(UInt8(carry & 0xff), at: 0)
                carry >>= 8
            }
        }
        let leadingZeros = address.prefix { $0 == "1" }.count
        bytes = Array(repeating: 0, count: leadingZeros) + bytes
        guard bytes.count == 25 else { return nil }
        let payload = Array(bytes[0..<21])
        let checksum = Array(SHA256.hash(data: Data(SHA256.hash(data: Data(payload))))).prefix(4)
        guard Array(checksum) == Array(bytes[21...]) else { return nil }
        switch payload[0] {
        case 0x00, 0x05: return .mainnet
        case 0x6f, 0xc4: return .test
        default: return nil
        }
    }

    // MARK: - Bech32 / Bech32m

    private static let bech32Charset = Array("qpzry9x8gf2tvdw0s3jn54khce6mua7l")
    private static let bech32Constant: UInt32 = 1
    private static let bech32mConstant: UInt32 = 0x2bc8_30a3

    private static func segwitFamily(_ address: String) -> Family? {
        guard address.count <= 90,
              address == address.lowercased() || address == address.uppercased() else { return nil }
        let lower = address.lowercased()
        guard let separator = lower.lastIndex(of: "1") else { return nil }
        let hrp = String(lower[..<separator])
        let family: Family
        switch hrp {
        case "bc": family = .mainnet
        case "tb": family = .test
        case "bcrt": family = .regtest
        default: return nil
        }
        var data: [UInt8] = []
        for character in lower[lower.index(after: separator)...] {
            guard let value = bech32Charset.firstIndex(of: character) else { return nil }
            data.append(UInt8(value))
        }
        guard data.count >= 7 else { return nil }
        let constant = polymod(hrpExpand(hrp) + data)
        guard constant == bech32Constant || constant == bech32mConstant else { return nil }

        let version = data[0]
        guard version <= 16,
              let program = convertBits(Array(data[1..<(data.count - 6)])),
              (2...40).contains(program.count) else { return nil }
        if version == 0 {
            guard constant == bech32Constant, program.count == 20 || program.count == 32 else { return nil }
        } else {
            guard constant == bech32mConstant else { return nil }
        }
        return family
    }

    private static func hrpExpand(_ hrp: String) -> [UInt8] {
        let scalars = hrp.unicodeScalars.map { UInt8($0.value) }
        return scalars.map { $0 >> 5 } + [0] + scalars.map { $0 & 31 }
    }

    private static func polymod(_ values: [UInt8]) -> UInt32 {
        let generator: [UInt32] = [0x3b6a_57b2, 0x2650_8e6d, 0x1ea1_19fa, 0x3d42_33dd, 0x2a14_62b3]
        var checksum: UInt32 = 1
        for value in values {
            let top = checksum >> 25
            checksum = (checksum & 0x1ff_ffff) << 5 ^ UInt32(value)
            for (bit, constant) in generator.enumerated() where (top >> UInt32(bit)) & 1 == 1 {
                checksum ^= constant
            }
        }
        return checksum
    }

    /// Regroups 5-bit words into bytes, rejecting non-zero or oversized padding.
    private static func convertBits(_ data: [UInt8]) -> [UInt8]? {
        var accumulator: UInt32 = 0
        var bits: UInt32 = 0
        var result: [UInt8] = []
        for value in data {
            accumulator = accumulator << 5 | UInt32(value)
            bits += 5
            while bits >= 8 {
                bits -= 8
                result.append(UInt8((accumulator >> bits) & 0xff))
            }
        }
        guard bits < 5, (accumulator << (8 - bits)) & 0xff == 0 else { return nil }
        return result
    }
}
