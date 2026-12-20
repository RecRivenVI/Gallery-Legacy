package imaging

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"strconv"
	"strings"
)

// Key names the observed source facts, never a machine path or catalog row ID.
func Key(platform, relative string, size, mtime int64) string {
	data, _ := json.Marshal([]string{"preview-v2", platform, strings.ToLower(strings.ReplaceAll(relative, `\`, "/")), strconv.FormatInt(size, 10), strconv.FormatInt(mtime, 10)})
	h := sha256.Sum256(data)
	return hex.EncodeToString(h[:])
}

func VariantKey(platform, relative string, size, mtime, variant int64) string {
	if variant != 0 {
		relative += "\x00" + strconv.FormatInt(variant, 10)
	}
	return Key(platform, relative, size, mtime)
}
