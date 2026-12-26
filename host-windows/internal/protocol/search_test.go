package protocol_test

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/rand/v2"
	"os"
	"testing"

	"lazy-remote/host-windows/internal/protocol"
)

type searchVectorFile struct {
	Version uint8          `json:"version"`
	Vectors []searchVector `json:"vectors"`
	Invalid []searchVector `json:"invalid"`
}

type searchVector struct {
	Name string `json:"name"`
	Type string `json:"type"`
	Hex  string `json:"hex"`
	// ReadOnly marks a datagram that is read but that no side writes.
	ReadOnly bool `json:"read_only"`
	Fields   struct {
		Nonce       string `json:"nonce"`
		Port        uint16 `json:"port"`
		Fingerprint string `json:"fingerprint"`
	} `json:"fields"`
}

func searchVectors(t *testing.T) searchVectorFile {
	t.Helper()
	raw, err := os.ReadFile(testdataPath(t, "search-messages.json"))
	if err != nil {
		t.Fatalf("read search-messages.json: %v", err)
	}
	var file searchVectorFile
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatalf("unmarshal search-messages.json: %v", err)
	}
	if file.Version != protocol.SearchVersion {
		t.Fatalf("vector file version = %d, want %d", file.Version, protocol.SearchVersion)
	}
	return file
}

func unhex(t *testing.T, s string) []byte {
	t.Helper()
	b, err := hex.DecodeString(s)
	if err != nil {
		t.Fatalf("invalid hex %q: %v", s, err)
	}
	return b
}

// SPEC-012 AC-25: the host writes and reads the datagrams of the search as the data shared with the app has them.
func TestSearchVectorsContract(t *testing.T) {
	covered := make(map[string]bool)
	for _, vec := range searchVectors(t).Vectors {
		t.Run(vec.Name, func(t *testing.T) {
			covered[vec.Type] = true
			want := unhex(t, vec.Hex)
			var written []byte
			switch vec.Type {
			case "SearchQuestion":
				question := protocol.SearchQuestion{Nonce: [16]byte(unhex(t, vec.Fields.Nonce))}
				if got, ok := protocol.DecodeSearchQuestion(want); !ok || got != question {
					t.Errorf("DecodeSearchQuestion = %+v, %v, want %+v", got, ok, question)
				}
				written = protocol.EncodeSearchQuestion(question)
			case "SearchAnswer":
				answer := protocol.SearchAnswer{
					Nonce:       [16]byte(unhex(t, vec.Fields.Nonce)),
					Port:        vec.Fields.Port,
					Fingerprint: [32]byte(unhex(t, vec.Fields.Fingerprint)),
				}
				if got, ok := protocol.DecodeSearchAnswer(want); !ok || got != answer {
					t.Errorf("DecodeSearchAnswer = %+v, %v, want %+v", got, ok, answer)
				}
				encoded, err := protocol.EncodeSearchAnswer(answer)
				if err != nil {
					t.Fatalf("EncodeSearchAnswer: %v", err)
				}
				written = encoded
			default:
				t.Fatalf("unsupported vector type %q", vec.Type)
			}
			if !vec.ReadOnly && !bytes.Equal(written, want) {
				t.Errorf("encoded bytes mismatch:\n got: %x\nwant: %x", written, want)
			}
		})
	}
	if !covered["SearchQuestion"] || !covered["SearchAnswer"] {
		t.Errorf("search-messages.json covers %v, want the question and the answer", covered)
	}
}

// SPEC-012 AC-25 and AC-27: another size, magic or version is refused, and so is an answer with port 0.
func TestSearchInvalidVectorsAreRefused(t *testing.T) {
	for _, vec := range searchVectors(t).Invalid {
		t.Run(vec.Name, func(t *testing.T) {
			datagram := unhex(t, vec.Hex)
			switch vec.Type {
			case "SearchQuestion":
				if got, ok := protocol.DecodeSearchQuestion(datagram); ok {
					t.Errorf("DecodeSearchQuestion accepted %+v", got)
				}
			case "SearchAnswer":
				if got, ok := protocol.DecodeSearchAnswer(datagram); ok {
					t.Errorf("DecodeSearchAnswer accepted %+v", got)
				}
			default:
				t.Fatalf("unsupported vector type %q", vec.Type)
			}
		})
	}
}

// SPEC-012 AC-25: the host never writes an answer that the app would refuse.
func TestSearchAnswerWithoutPortIsNotWritten(t *testing.T) {
	if _, err := protocol.EncodeSearchAnswer(protocol.SearchAnswer{}); !errors.Is(err, protocol.ErrInvalidFieldValue) {
		t.Fatalf("EncodeSearchAnswer err = %v, want %v", err, protocol.ErrInvalidFieldValue)
	}
}

// SPEC-012 AC-27: whatever arrives at the port, reading it never panics, and only a message of the search is read.
func TestSearchDecodersSurviveRandomBytes(t *testing.T) {
	random := rand.New(rand.NewPCG(1, 2)) // a fixed seed, so that a failure happens again
	headers := []string{"LZRQ\x01", "LZRA\x01"}
	read := 0
	for range 100_000 {
		// Around the two sizes, where a wrong length check would show.
		datagram := make([]byte, random.IntN(2*protocol.SearchQuestionSize))
		for i := range datagram {
			datagram[i] = byte(random.Uint32())
		}
		// Most of them get a valid header, so that the body is read too.
		if header := random.IntN(3); header < len(headers) {
			copy(datagram, headers[header])
		}
		if question, ok := protocol.DecodeSearchQuestion(datagram); ok {
			read++
			written := protocol.EncodeSearchQuestion(question)
			if len(datagram) != protocol.SearchQuestionSize || !bytes.Equal(written[:21], datagram[:21]) {
				t.Fatalf("read %+v from %x", question, datagram)
			}
		}
		if answer, ok := protocol.DecodeSearchAnswer(datagram); ok {
			read++
			written, err := protocol.EncodeSearchAnswer(answer)
			if err != nil || !bytes.Equal(written, datagram) {
				t.Fatalf("read %+v from %x: %v", answer, datagram, err)
			}
		}
	}
	if read == 0 {
		t.Fatal("no datagram was read: the generator no longer reaches the body")
	}
}
