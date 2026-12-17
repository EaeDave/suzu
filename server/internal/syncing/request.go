package syncing

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"regexp"
	"strings"
	"unicode/utf8"
)

// Limits of one sync request.
const (
	// MaxChanges is the most rows one request may send.
	MaxChanges = 1000
	// Page is the most rows one answer carries; the rest come with More.
	Page = 2000
	// maxText is the longest text value, in characters.
	maxText = 4000
	// maxID is the longest row id, in characters.
	maxID = 100
	// maxSince is the largest cursor a JSON number carries exactly (2^53 - 1).
	maxSince = 1<<53 - 1
)

// stamp is exactly what the plugin's toISOString() writes. Stamps are compared
// as text, so a single format keeps "later" meaning later.
var stamp = regexp.MustCompile(`^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$`)

// Request is a checked sync request: the client's cursor and the rows it
// changed.
type Request struct {
	Since int64
	Rows  []Row
}

// Row is one changed row of Table; Values holds one value per column, in
// Table.Columns order: string, int64, float64 or nil.
type Row struct {
	Table  Table
	Values []any
}

// ID is the row's id.
func (r Row) ID() string {
	id, _ := r.Values[0].(string)
	return id
}

// Change is one row as JSON carries it in an answer, untouched from Postgres.
type Change struct {
	Table string          `json:"table"`
	Row   json.RawMessage `json:"row"`
}

// Response answers a sync: Rev is the cursor to send next time, More says
// another page waits.
type Response struct {
	Rev     int64    `json:"rev"`
	More    bool     `json:"more"`
	Changes []Change `json:"changes"`
}

// InvalidError is a request the server refuses, naming the bad value and what
// it expected.
type InvalidError struct {
	msg string
}

func (e *InvalidError) Error() string { return e.msg }

func invalid(format string, args ...any) error {
	return &InvalidError{msg: fmt.Sprintf(format, args...)}
}

// IsInvalid reports whether err is a refused request rather than a failure.
func IsInvalid(err error) bool {
	var target *InvalidError
	return errors.As(err, &target)
}

type wireRequest struct {
	Since   json.RawMessage `json:"since"`
	Changes *[]struct {
		Table *string                    `json:"table"`
		Row   map[string]json.RawMessage `json:"row"`
	} `json:"changes"`
}

// ParseRequest reads and checks a sync request body. An empty body is an
// empty request. Fields other than since and changes are ignored, as the
// plugin may add some later.
func ParseRequest(body []byte) (Request, error) {
	if len(bytes.TrimSpace(body)) == 0 {
		return Request{}, nil
	}
	var wire wireRequest
	decoder := json.NewDecoder(bytes.NewReader(body))
	decoder.UseNumber()
	if err := decoder.Decode(&wire); err != nil {
		var typeErr *json.UnmarshalTypeError
		if errors.As(err, &typeErr) {
			return Request{}, invalid("%s is %s, expected %s", fieldOf(typeErr), typeErr.Value, expectedOf(typeErr.Field))
		}
		return Request{}, invalid("body is not JSON, expected { since, changes }")
	}
	if err := decoder.Decode(&struct{}{}); err != io.EOF {
		return Request{}, invalid("body has more after the JSON object, expected one object")
	}
	since, ok := parseSince(wire.Since)
	if !ok {
		return Request{}, invalid("since is %s, expected a rev (whole number from 0)", wire.Since)
	}
	req := Request{Since: since}
	if wire.Changes == nil {
		return req, nil
	}
	changes := *wire.Changes
	if len(changes) > MaxChanges {
		return Request{}, invalid("changes has %d rows, expected at most %d per sync", len(changes), MaxChanges)
	}
	req.Rows = make([]Row, 0, len(changes))
	for i, change := range changes {
		if change.Table == nil {
			return Request{}, invalid("changes[%d].table is missing, expected one of %s", i, tableNames())
		}
		t, ok := TableNamed(*change.Table)
		if !ok {
			return Request{}, invalid("changes[%d].table is %q, expected one of %s", i, *change.Table, tableNames())
		}
		if change.Row == nil {
			return Request{}, invalid("changes[%d].row is missing, expected an object", i)
		}
		row, err := parseRow(t, change.Row, fmt.Sprintf("changes[%d].%s", i, t.Name))
		if err != nil {
			return Request{}, err
		}
		req.Rows = append(req.Rows, row)
	}
	return req, nil
}

// parseSince reads the cursor: missing or null is 0; a quoted number is not
// a number.
func parseSince(raw json.RawMessage) (int64, bool) {
	if len(raw) == 0 || string(raw) == "null" {
		return 0, true
	}
	var number json.Number
	if raw[0] == '"' || json.Unmarshal(raw, &number) != nil {
		return 0, false
	}
	return wholeNumber(number, 0, maxSince)
}

func fieldOf(err *json.UnmarshalTypeError) string {
	if err.Field == "" {
		return "body"
	}
	return err.Field
}

func expectedOf(field string) string {
	switch {
	case field == "":
		return "an object { since, changes }"
	case field == "changes":
		return "a list [{ table, row }]"
	case strings.HasSuffix(field, ".row"):
		return "an object"
	case strings.HasSuffix(field, ".table"):
		return "a table name"
	default:
		return "the shape { since, changes: [{ table, row }] }"
	}
}

func tableNames() string {
	names := make([]string, len(Tables))
	for i, t := range Tables {
		names[i] = t.Name
	}
	return strings.Join(names, ", ")
}

func parseRow(t Table, raw map[string]json.RawMessage, where string) (Row, error) {
	for key := range raw {
		if !hasColumn(t, key) {
			return Row{}, invalid("%s.%s is not a column of %s", where, key, t.Name)
		}
	}
	values := make([]any, len(t.Columns))
	for i, column := range t.Columns {
		value, err := parseValue(column, raw[column.Name], where+"."+column.Name)
		if err != nil {
			return Row{}, err
		}
		values[i] = value
	}
	id := values[0].(string)
	if n := utf8.RuneCountInString(id); n == 0 || n > maxID {
		return Row{}, invalid("%s.id has %d characters, expected 1 to %d", where, n, maxID)
	}
	for i, column := range t.Columns {
		if column.Name != ColumnUpdatedAt && column.Name != ColumnDeletedAt {
			continue
		}
		if text, ok := values[i].(string); ok && !stamp.MatchString(text) {
			return Row{}, invalid("%s.%s is %q, expected an ISO time in UTC like 2026-12-17T10:00:00.000Z", where, column.Name, text)
		}
	}
	return Row{Table: t, Values: values}, nil
}

func hasColumn(t Table, name string) bool {
	for _, c := range t.Columns {
		if c.Name == name {
			return true
		}
	}
	return false
}

// parseValue checks one JSON value against its column: missing and null are
// the same, as in the plugin's SQLite.
func parseValue(column Column, raw json.RawMessage, where string) (any, error) {
	if len(raw) == 0 || string(raw) == "null" {
		if column.Required {
			return nil, invalid("%s is missing, expected %s", where, column.Kind)
		}
		return nil, nil
	}
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.UseNumber()
	var value any
	if err := decoder.Decode(&value); err != nil {
		return nil, invalid("%s is not JSON, expected %s", where, column.Kind)
	}
	switch column.Kind {
	case Text:
		text, ok := value.(string)
		if !ok {
			return nil, invalid("%s is %s, expected text", where, raw)
		}
		if n := utf8.RuneCountInString(text); n > maxText {
			return nil, invalid("%s has %d characters, expected at most %d", where, n, maxText)
		}
		if strings.ContainsRune(text, 0) {
			return nil, invalid("%s has a NUL character, which Postgres text cannot hold", where)
		}
		return text, nil
	case Int:
		number, ok := value.(json.Number)
		if !ok {
			return nil, invalid("%s is %s, expected a whole number", where, raw)
		}
		whole, ok := wholeNumber(number, math.MinInt32, math.MaxInt32)
		if !ok {
			return nil, invalid("%s is %s, expected a whole number within ±%d", where, number, math.MaxInt32)
		}
		return whole, nil
	default:
		number, ok := value.(json.Number)
		if !ok {
			return nil, invalid("%s is %s, expected a number", where, raw)
		}
		real, err := number.Float64()
		if err != nil || math.IsInf(real, 0) || math.IsNaN(real) {
			return nil, invalid("%s is %s, expected a number", where, number)
		}
		return real, nil
	}
}

// wholeNumber reads a JSON number that has no fraction (1e3 counts, 1.5 does
// not) within [low, high].
func wholeNumber(number json.Number, low, high int64) (int64, bool) {
	if whole, err := number.Int64(); err == nil {
		return whole, whole >= low && whole <= high
	}
	real, err := number.Float64()
	if err != nil || real != math.Trunc(real) || real < float64(low) || real > float64(high) {
		return 0, false
	}
	return int64(real), true
}
