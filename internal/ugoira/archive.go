// Package ugoira validates and reads the local Pixiv animation representation.
package ugoira

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"image"
	_ "image/jpeg"
	_ "image/png"
	"io"
	"os"
	"path"
	"path/filepath"
	"strings"

	"github.com/RecRivenVI/Gallery-Legacy/internal/library"
)

const maxFrames = 4096
const maxFrameSize = 24 << 20

type Frame struct {
	Name  string `json:"file"`
	Delay int    `json:"delay"`
}

func ParseSidecar(body []byte, sourceID string) ([]Frame, error) {
	var doc struct {
		ID     json.RawMessage `json:"id"`
		Type   string          `json:"type"`
		Frames []Frame         `json:"frames"`
	}
	if err := json.Unmarshal(body, &doc); err != nil {
		return nil, fmt.Errorf("decode Ugoira timing: %w", err)
	}
	if doc.Type != "ugoira" || sourceID == "" || strings.Trim(string(doc.ID), "\"") != sourceID ||
		len(doc.Frames) == 0 || len(doc.Frames) > maxFrames {
		return nil, errors.New("invalid Ugoira identity or timing")
	}
	for _, frame := range doc.Frames {
		if !memberName(frame.Name) || frame.Delay <= 0 || frame.Delay > 60000 {
			return nil, errors.New("invalid Ugoira frame")
		}
	}
	return doc.Frames, nil
}

func memberName(name string) bool {
	return name != "" && name == path.Base(name) && !strings.ContainsAny(name, "\\:\x00") &&
		frameType(name) != ""
}

func frameType(name string) string {
	switch strings.ToLower(filepath.Ext(name)) {
	case ".jpg", ".jpeg":
		return "jpeg"
	case ".png":
		return "png"
	}
	return ""
}

type Archive struct {
	file    *os.File
	members map[string]*zip.File
}

func (a *Archive) Close() error { return a.file.Close() }

func Open(root, filename string, size, mtime int64) (*Archive, error) {
	f, err := library.OpenSource(root, filename)
	if err != nil {
		return nil, err
	}
	a, err := open(f, size, mtime)
	if err != nil {
		f.Close()
	}
	return a, err
}

func open(f *os.File, size, mtime int64) (*Archive, error) {
	info, err := f.Stat()
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Size() != size || info.ModTime().UnixNano()/100 != mtime/100 ||
		size < 22 || size > 512<<20 {
		return nil, errors.New("Ugoira archive changed or exceeds size bounds")
	}
	if err = checkDirectoryBound(f, size); err != nil {
		return nil, err
	}
	z, err := zip.NewReader(f, size)
	if err != nil {
		return nil, fmt.Errorf("read Ugoira archive: %w", err)
	}
	a := &Archive{file: f, members: make(map[string]*zip.File, len(z.File))}
	for _, member := range z.File {
		if !memberName(member.Name) {
			continue
		}
		if a.members[member.Name] != nil || !member.Mode().IsRegular() ||
			member.UncompressedSize64 == 0 || member.UncompressedSize64 > maxFrameSize {
			return nil, errors.New("invalid or duplicate Ugoira member")
		}
		a.members[member.Name] = member
	}
	return a, nil
}

// Bound the central directory before archive/zip reads it. Ugoira uses ordinary
// single-disk ZIPs. ZIP64 and split ZIPs do not fit this playback contract.
func checkDirectoryBound(f *os.File, size int64) error {
	tail := make([]byte, min(size, 22+65535))
	if _, err := f.ReadAt(tail, size-int64(len(tail))); err != nil {
		return fmt.Errorf("read Ugoira directory boundary: %w", err)
	}
	for i := len(tail) - 22; i >= 0; i-- {
		p := tail[i:]
		if string(p[:4]) != "PK\x05\x06" || int(binary.LittleEndian.Uint16(p[20:])) != len(p)-22 {
			continue
		}
		count := binary.LittleEndian.Uint16(p[10:])
		if binary.LittleEndian.Uint32(p[4:]) == 0 && count == binary.LittleEndian.Uint16(p[8:]) &&
			count > 0 && count <= maxFrames && binary.LittleEndian.Uint32(p[12:]) <= 8<<20 {
			return nil
		}
		break
	}
	return errors.New("invalid or oversized Ugoira directory")
}

func (a *Archive) Validate(frames []Frame) error {
	for _, frame := range frames {
		if a.members[frame.Name] == nil {
			return errors.New("Ugoira frame missing from archive")
		}
	}
	if _, _, err := a.Frame(frames[0].Name); err != nil {
		return err
	}
	if len(frames) > 1 {
		_, _, err := a.Frame(frames[len(frames)-1].Name)
		return err
	}
	return nil
}

func (a *Archive) Frame(name string) ([]byte, string, error) {
	member := a.members[name]
	if member == nil {
		return nil, "", errors.New("Ugoira frame unavailable")
	}
	r, err := member.Open()
	if err != nil {
		return nil, "", fmt.Errorf("open Ugoira frame: %w", err)
	}
	defer r.Close()
	data, err := io.ReadAll(io.LimitReader(r, int64(member.UncompressedSize64)+1))
	if err != nil {
		return nil, "", fmt.Errorf("read Ugoira frame: %w", err)
	}
	info, format, err := image.DecodeConfig(bytes.NewReader(data))
	if err != nil {
		return nil, "", fmt.Errorf("decode Ugoira frame header: %w", err)
	}
	if uint64(len(data)) != member.UncompressedSize64 || format != frameType(name) ||
		info.Width < 1 || info.Height < 1 || int64(info.Width)*int64(info.Height) > 32<<20 {
		return nil, "", errors.New("invalid or oversized Ugoira frame")
	}
	return data, "image/" + format, nil
}
