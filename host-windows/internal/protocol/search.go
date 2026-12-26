package protocol

import "encoding/binary"

// The search on the local network of docs/specs/SPEC-012-known-computers.md: the phone asks by UDP and the host answers
// with who it is and where it listens. Each message is one datagram, and the search has a version of its own, which
// does not follow Version.
const (
	// SearchVersion is the version of the two messages.
	SearchVersion uint8 = 1

	// SearchQuestionSize is larger than SearchAnswerSize so that nobody can use the host to flood someone else.
	SearchQuestionSize = 64
	// SearchAnswerSize is the exact size of an answer.
	SearchAnswerSize = 55

	searchQuestionMagic = "LZRQ"
	searchAnswerMagic   = "LZRA"
)

// SearchQuestion is what a phone asks.
type SearchQuestion struct {
	// Nonce is random and new in each question.
	Nonce [16]byte
}

// SearchAnswer is what a host says of itself. It proves nothing: the certificate is checked in TLS.
type SearchAnswer struct {
	// Nonce is the one of the question.
	Nonce [16]byte
	// Port is the TCP port of the host, never 0.
	Port uint16
	// Fingerprint is the SHA-256 of the certificate of the host.
	Fingerprint [32]byte
}

// EncodeSearchQuestion returns the datagram of q, padded with zeros.
func EncodeSearchQuestion(q SearchQuestion) []byte {
	datagram := make([]byte, SearchQuestionSize)
	copy(datagram, searchQuestionMagic)
	datagram[4] = SearchVersion
	copy(datagram[5:21], q.Nonce[:])
	return datagram
}

// DecodeSearchQuestion reads a datagram as a question; ok is false for anything else. The padding is not checked.
func DecodeSearchQuestion(datagram []byte) (q SearchQuestion, ok bool) {
	if !isSearchMessage(datagram, searchQuestionMagic, SearchQuestionSize) {
		return SearchQuestion{}, false
	}
	copy(q.Nonce[:], datagram[5:21])
	return q, true
}

// EncodeSearchAnswer returns the datagram of a. Port 0 is refused: a phone would ignore the answer.
func EncodeSearchAnswer(a SearchAnswer) ([]byte, error) {
	if a.Port == 0 {
		return nil, wrapError(ErrInvalidFieldValue, "search answer port=0")
	}
	datagram := make([]byte, SearchAnswerSize)
	copy(datagram, searchAnswerMagic)
	datagram[4] = SearchVersion
	copy(datagram[5:21], a.Nonce[:])
	binary.BigEndian.PutUint16(datagram[21:23], a.Port)
	copy(datagram[23:], a.Fingerprint[:])
	return datagram, nil
}

// DecodeSearchAnswer reads a datagram as an answer; ok is false for anything else.
func DecodeSearchAnswer(datagram []byte) (a SearchAnswer, ok bool) {
	if !isSearchMessage(datagram, searchAnswerMagic, SearchAnswerSize) {
		return SearchAnswer{}, false
	}
	copy(a.Nonce[:], datagram[5:21])
	a.Port = binary.BigEndian.Uint16(datagram[21:23])
	copy(a.Fingerprint[:], datagram[23:])
	if a.Port == 0 {
		return SearchAnswer{}, false
	}
	return a, true
}

// isSearchMessage checks what the two messages have in common. The size comes first: it guards the other indexes.
func isSearchMessage(datagram []byte, magic string, size int) bool {
	return len(datagram) == size && string(datagram[:4]) == magic && datagram[4] == SearchVersion
}
