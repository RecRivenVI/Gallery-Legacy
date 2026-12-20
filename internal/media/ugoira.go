package media

import (
	"encoding/binary"
	"encoding/json"
	"fmt"
	"net/http"
	"strconv"

	"github.com/RecRivenVI/Gallery-Legacy/internal/instance"
	"github.com/RecRivenVI/Gallery-Legacy/internal/reading"
	"github.com/RecRivenVI/Gallery-Legacy/internal/ugoira"
)

func ResolveUgoira(config instance.Config, row reading.Row) (File, error) {
	relative, _ := row["zip_relative"].(string)
	if relative == "" {
		return File{}, Failure("MEDIA_UNAVAILABLE", 404)
	}
	archive := make(reading.Row, len(row))
	for key, value := range row {
		archive[key] = value
	}
	archive["relative_path"] = relative
	archive["filesystem_media_type"] = "image"
	f, err := Resolve(config, archive)
	if err != nil {
		return File{}, err
	}
	if f.Info.Size() != archive["zip_size"] || f.Info.ModTime().UnixNano()/100 != archive["zip_mtime"].(int64)/100 {
		return File{}, Failure("MEDIA_IDENTITY_CHANGED", 409)
	}
	encoded, _ := archive["frames"].(string)
	f.variant, _ = archive["zip_version"].(int64)
	if err = json.Unmarshal([]byte(encoded), &f.frames); err != nil {
		return File{}, fmt.Errorf("read registered Ugoira timing: %w", err)
	}
	if len(f.frames) == 0 {
		return File{}, Failure("MEDIA_UNAVAILABLE", 404)
	}
	return f, nil
}

func (s *Service) ServeUgoira(w http.ResponseWriter, r *http.Request, f File, rawFrame string) error {
	w.Header().Set("Cache-Control", "private, no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if rawFrame == "" {
		delays := make([]int, len(f.frames))
		for i, frame := range f.frames {
			delays[i] = frame.Delay
		}
		w.Header().Set("Content-Type", "application/json")
		if r.Method == http.MethodHead {
			return nil
		}
		return json.NewEncoder(w).Encode(struct {
			Delays []int `json:"delays"`
		}{delays})
	}
	index, err := strconv.Atoi(rawFrame)
	if err != nil || index < 0 || index >= len(f.frames) {
		return Failure("INVALID_INPUT", 400)
	}
	select {
	case s.ugoiraSlots <- struct{}{}:
		defer func() { <-s.ugoiraSlots }()
	case <-r.Context().Done():
		return r.Context().Err()
	}
	if rawCount := r.URL.Query().Get("count"); rawCount != "" {
		count, err := strconv.Atoi(rawCount)
		if err != nil || count < 1 || count > 8 {
			return Failure("INVALID_INPUT", 400)
		}
		return serveUgoiraBatch(w, r, f, index, count)
	}
	data, contentType, err := ugoiraFrame(f, index)
	if err != nil {
		return Failure("MEDIA_UNAVAILABLE", 404)
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Content-Length", strconv.Itoa(len(data)))
	if r.Method == http.MethodHead {
		return nil
	}
	_, err = w.Write(data)
	return err
}

func serveUgoiraBatch(w http.ResponseWriter, r *http.Request, f File, start, count int) error {
	archive, err := ugoira.Open(f.Root, f.Path, f.Info.Size(), f.Info.ModTime().UnixNano())
	if err != nil {
		return Failure("MEDIA_UNAVAILABLE", 404)
	}
	defer archive.Close()
	var body []byte
	for _, frame := range f.frames[start:min(start+count, len(f.frames))] {
		if err := r.Context().Err(); err != nil {
			return err
		}
		data, _, err := archive.Frame(frame.Name)
		if err != nil {
			return Failure("MEDIA_UNAVAILABLE", 404)
		}
		if len(body)+4+len(data) > 32<<20 {
			break
		}
		body = binary.BigEndian.AppendUint32(body, uint32(len(data)))
		body = append(body, data...)
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	if r.Method == http.MethodHead {
		return nil
	}
	_, err = w.Write(body)
	return err
}

func ugoiraFrame(f File, index int) ([]byte, string, error) {
	a, err := ugoira.Open(f.Root, f.Path, f.Info.Size(), f.Info.ModTime().UnixNano())
	if err != nil {
		return nil, "", err
	}
	defer a.Close()
	return a.Frame(f.frames[index].Name)
}
