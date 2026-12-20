package media

import (
	"bytes"
	"encoding/binary"
	"hash/crc32"
	"testing"
)

func TestPNGHeaderAnimation(t *testing.T) {
	var acTL [20]byte
	binary.BigEndian.PutUint32(acTL[:], 8)
	copy(acTL[4:], "acTL")
	binary.BigEndian.PutUint32(acTL[8:], 2)
	binary.BigEndian.PutUint32(acTL[16:], crc32.ChecksumIEEE(acTL[4:16]))
	for _, test := range []struct {
		name, want string
		chunk      []byte
	}{
		{"static", "image", []byte("\x00\x00\x00\x00IDAT\x00\x00\x00\x00")},
		{"animated", "animation", acTL[:]},
		{"truncated", "", acTL[:17]},
	} {
		t.Run(test.name, func(t *testing.T) {
			body := append([]byte("\x89PNG\r\n\x1a\n"), test.chunk...)
			if got := pngKind(bytes.NewReader(body), int64(len(body))); got != test.want {
				t.Fatalf("%q, want %q", got, test.want)
			}
		})
	}
}
