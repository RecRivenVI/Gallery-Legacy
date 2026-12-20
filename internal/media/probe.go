package media

import (
	"encoding/binary"
	"hash/crc32"
	"io"
	"path/filepath"
	"strings"

	"github.com/RecRivenVI/Gallery-Legacy/internal/library"
)

func probeImage(f File) string {
	format := strings.ToLower(filepath.Ext(f.Path))
	if format != ".png" && format != ".webp" {
		return ""
	}
	file, err := library.OpenSource(f.Root, f.Path)
	if err != nil {
		return ""
	}
	defer file.Close()
	var kind string
	if format == ".webp" {
		kind = webpKind(file)
	} else {
		kind = pngKind(file, f.Info.Size())
	}
	if info, err := file.Stat(); err != nil || info.Size() != f.Info.Size() || !info.ModTime().Equal(f.Info.ModTime()) {
		return ""
	}
	return kind
}

func pngKind(r io.ReadSeeker, size int64) string {
	var header [8]byte
	if _, err := io.ReadFull(r, header[:]); err != nil || string(header[:]) != "\x89PNG\r\n\x1a\n" {
		return ""
	}
	for offset := int64(8); offset+12 <= size && offset < 8<<20; {
		if _, err := io.ReadFull(r, header[:]); err != nil {
			return ""
		}
		length := int64(binary.BigEndian.Uint32(header[:4]))
		if offset+12+length > size {
			return ""
		}
		if string(header[4:]) == "IDAT" {
			return "image"
		}
		if string(header[4:]) == "acTL" {
			if length != 8 {
				return ""
			}
			var chunk [16]byte
			copy(chunk[:4], header[4:])
			if _, err := io.ReadFull(r, chunk[4:]); err != nil ||
				crc32.ChecksumIEEE(chunk[:12]) != binary.BigEndian.Uint32(chunk[12:]) {
				return ""
			}
			frames := binary.BigEndian.Uint32(chunk[4:8])
			if frames > 1 {
				return "animation"
			}
			if frames == 1 {
				return "image"
			}
			return ""
		}
		offset += 12 + length
		if _, err := r.Seek(offset, io.SeekStart); err != nil {
			return ""
		}
	}
	return ""
}

func webpKind(r io.Reader) string {
	var header [21]byte
	if _, err := io.ReadFull(r, header[:20]); err != nil ||
		string(header[:4]) != "RIFF" || string(header[8:12]) != "WEBP" {
		return ""
	}
	switch string(header[12:16]) {
	case "VP8 ", "VP8L":
		return "image"
	case "VP8X":
		if binary.LittleEndian.Uint32(header[16:20]) != 10 {
			return ""
		}
		if _, err := io.ReadFull(r, header[20:]); err != nil {
			return ""
		}
		if header[20]&2 != 0 {
			return "animation"
		}
		return "image"
	}
	return ""
}
