package app

import (
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
)

func TestRedirectAddsUTMAndCounts(t *testing.T) {
	store, err := NewFileStore(filepath.Join(t.TempDir(), "links.json"), "https://foodsave.kz/catalog?city=almaty#boxes")
	if err != nil {
		t.Fatal(err)
	}
	handler := NewHandler(store, strings.Repeat("x", 20), "https://qr.foodsave.kz", slog.New(slog.NewTextHandler(io.Discard, nil)))

	request := httptest.NewRequest(http.MethodGet, "/go/tshirt", nil)
	response := httptest.NewRecorder()
	handler.ServeHTTP(response, request)

	if response.Code != http.StatusFound {
		t.Fatalf("status = %d, want 302", response.Code)
	}
	got, err := url.Parse(response.Header().Get("Location"))
	if err != nil {
		t.Fatal(err)
	}
	if got.Query().Get("city") != "almaty" || got.Query().Get("utm_source") != "qr" || got.Query().Get("utm_medium") != "offline" || got.Query().Get("utm_campaign") != "tshirt" || got.Fragment != "boxes" {
		t.Fatalf("unexpected redirect: %s", got)
	}
	if clicks := store.List()[4].Clicks; clicks != 1 { // sorted: b2b, b2c, social, stand, tshirt
		t.Fatalf("clicks = %d, want 1", clicks)
	}
}

func TestHeadDoesNotCount(t *testing.T) {
	store, _ := NewFileStore(filepath.Join(t.TempDir(), "links.json"), "https://foodsave.kz")
	handler := NewHandler(store, strings.Repeat("x", 20), "https://qr.foodsave.kz", slog.Default())
	response := httptest.NewRecorder()
	handler.ServeHTTP(response, httptest.NewRequest(http.MethodHead, "/go/b2b", nil))
	if response.Code != http.StatusFound {
		t.Fatalf("status = %d", response.Code)
	}
	if store.List()[0].Clicks != 0 {
		t.Fatal("HEAD request must not count as a click")
	}
}

func TestAdminRequiresTokenAndUpdates(t *testing.T) {
	token := strings.Repeat("secret", 4)
	store, _ := NewFileStore(filepath.Join(t.TempDir(), "links.json"), "https://foodsave.kz")
	handler := NewHandler(store, token, "https://qr.foodsave.kz", slog.Default())

	unauthorized := httptest.NewRecorder()
	handler.ServeHTTP(unauthorized, httptest.NewRequest(http.MethodGet, "/api/links", nil))
	if unauthorized.Code != http.StatusUnauthorized {
		t.Fatalf("status = %d, want 401", unauthorized.Code)
	}

	body := `{"destination":"https://foodsave.kz/partners?lang=ru","utm_source":"qr","utm_medium":"print","utm_campaign":"expo"}`
	request := httptest.NewRequest(http.MethodPut, "/api/links/b2b", strings.NewReader(body))
	request.Header.Set("Authorization", "Bearer "+token)
	response := httptest.NewRecorder()
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusOK {
		t.Fatalf("status = %d: %s", response.Code, response.Body.String())
	}
	var updated Link
	if err := json.Unmarshal(response.Body.Bytes(), &updated); err != nil {
		t.Fatal(err)
	}
	if updated.Destination != "https://foodsave.kz/partners?lang=ru" || updated.UTMCampaign != "expo" {
		t.Fatalf("unexpected link: %+v", updated)
	}
}

func TestRejectsUnsafeDestination(t *testing.T) {
	for _, destination := range []string{"javascript:alert(1)", "//evil.example", "https://user:pass@example.com"} {
		if err := (UpdateLink{Destination: destination}).Validate(); err == nil {
			t.Fatalf("destination %q must be rejected", destination)
		}
	}
}
