package syncing

import (
	"fmt"
	"strings"
	"testing"
)

func taskJSON(extra string) string {
	row := `"id":"t-1","title":"Pagar luz","day":"2026-12-20","important":1,"created_at":"2026-12-17T10:00:00.000Z","wont_do":0,"updated_at":"2026-12-17T10:00:00.000Z"`
	if extra != "" {
		row += "," + extra
	}
	return `{"since":3,"changes":[{"table":"tasks","row":{` + row + `}}]}`
}

func TestParseRequestAcceptsAPluginRow(t *testing.T) {
	req, err := ParseRequest([]byte(taskJSON(`"time":null,"icon":"home"`)))
	if err != nil {
		t.Fatalf("a valid row is refused: %v", err)
	}
	if req.Since != 3 || len(req.Rows) != 1 {
		t.Fatalf("got since %d and %d rows, want 3 and 1", req.Since, len(req.Rows))
	}
	row := req.Rows[0]
	if row.Table.Name != "tasks" || row.ID() != "t-1" {
		t.Fatalf("got table %q id %q, want tasks t-1", row.Table.Name, row.ID())
	}
	values := map[string]any{}
	for i, c := range row.Table.Columns {
		values[c.Name] = row.Values[i]
	}
	if values["important"] != int64(1) || values["title"] != "Pagar luz" || values["icon"] != "home" {
		t.Fatalf("values are typed wrong: %#v", values)
	}
	if values["time"] != nil || values["deleted_at"] != nil {
		t.Fatalf("null and missing optional columns must be nil: %#v", values)
	}
}

func TestParseRequestEmptyBodies(t *testing.T) {
	for _, body := range []string{"", "{}", `{"since":null}`, `{"since":0,"changes":[]}`, `{"since":5,"extra":true}`} {
		req, err := ParseRequest([]byte(body))
		if err != nil {
			t.Errorf("%q is refused: %v", body, err)
			continue
		}
		if len(req.Rows) != 0 {
			t.Errorf("%q has rows", body)
		}
	}
	if req, _ := ParseRequest([]byte(`{"since":1e3}`)); req.Since != 1000 {
		t.Errorf("since 1e3 is %d, want 1000 (JSON numbers may use exponents)", req.Since)
	}
	if req, err := ParseRequest([]byte(`{"Since":5,"CHANGES":[{"table":"tasks"}]}`)); err != nil || req.Since != 0 || len(req.Rows) != 0 {
		t.Errorf("keys in another case are other keys, ignored: got %+v, %v", req, err)
	}
}

func TestParseRequestRefusesBadInput(t *testing.T) {
	tooMany := `{"changes":[` + strings.TrimSuffix(strings.Repeat(`{"table":"tasks","row":{}},`, MaxChanges+1), ",") + `]}`
	cases := []struct {
		name, body, fragment string
	}{
		{"not JSON", "{", "not JSON"},
		{"only spaces", "  ", "not JSON"},
		{"trailing data", `{} {}`, "not JSON"},
		{"not an object", `[]`, "body is a list, expected an object"},
		{"null body", `null`, "body is null"},
		{"null changes", `{"changes":null}`, "changes is null, expected a list"},
		{"change not an object", `{"changes":[5]}`, "changes[0] is a number"},
		{"table not text", `{"changes":[{"table":5,"row":{}}]}`, "changes[0].table is 5"},
		{"row not an object", `{"changes":[{"table":"tasks","row":[]}]}`, "changes[0].row is []"},
		{"negative since", `{"since":-1}`, "since"},
		{"fraction since", `{"since":1.5}`, "since"},
		{"quoted since", `{"since":"3"}`, "since"},
		{"since past 2^53", `{"since":1e21}`, "since"},
		{"changes not a list", `{"changes":{}}`, "a list"},
		{"too many changes", tooMany, "at most 1000"},
		{"unknown table", `{"changes":[{"table":"prefs","row":{}}]}`, `"prefs"`},
		{"missing table", `{"changes":[{"row":{}}]}`, "table is missing"},
		{"missing row", `{"changes":[{"table":"tasks"}]}`, "row is missing"},
		{"local column", taskJSON(`"notified_at":"x"`), "notified_at is not a column of tasks"},
		{"missing required", taskJSON(`"title":null`), "title is missing, expected text"},
		{"number as text", taskJSON(`"title":5`), "expected text"},
		{"fraction as int", taskJSON(`"important":1.5`), "whole number"},
		{"int past INTEGER", taskJSON(`"important":3000000000`), "within"},
		{"text as int", taskJSON(`"important":"1"`), "whole number"},
		{"NUL in text", taskJSON(`"title":"a\u0000b"`), "NUL"},
		{"long text", taskJSON(fmt.Sprintf(`"title":%q`, strings.Repeat("x", maxText+1))), "at most 4000"},
		{"empty id", strings.Replace(taskJSON(""), `"id":"t-1"`, `"id":""`, 1), "id has 0 characters"},
		{"stamp without millis", strings.Replace(taskJSON(""), `"updated_at":"2026-12-17T10:00:00.000Z"`, `"updated_at":"2026-12-17T10:00:00Z"`, 1), "ISO time"},
		{"bad deleted_at", taskJSON(`"deleted_at":"ontem"`), "deleted_at"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			_, err := ParseRequest([]byte(c.body))
			if err == nil {
				t.Fatalf("accepted, want an error with %q", c.fragment)
			}
			if !IsInvalid(err) {
				t.Fatalf("%v is not an InvalidError", err)
			}
			if !strings.Contains(err.Error(), c.fragment) {
				t.Fatalf("error %q does not name %q", err, c.fragment)
			}
		})
	}
}

func TestEveryTableHasIDAndStampsInOrder(t *testing.T) {
	for _, table := range Tables() {
		names := table.ColumnNames()
		if names[0] != ColumnID || names[len(names)-2] != ColumnUpdatedAt || names[len(names)-1] != ColumnDeletedAt {
			t.Errorf("%s columns are %v, want id first and updated_at, deleted_at last", table.Name, names)
		}
	}
}
