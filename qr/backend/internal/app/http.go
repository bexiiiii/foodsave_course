package app

import (
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"strings"
)

type Handler struct {
	store      Store
	token      string
	publicBase string
	logger     *slog.Logger
}

func NewHandler(store Store, token, publicBase string, logger *slog.Logger) http.Handler {
	h := &Handler{store: store, token: token, publicBase: strings.TrimRight(publicBase, "/"), logger: logger}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", h.health)
	mux.HandleFunc("GET /go/{slug}", h.redirect)
	mux.HandleFunc("HEAD /go/{slug}", h.redirect)
	mux.HandleFunc("GET /api/links", h.requireToken(h.list))
	mux.HandleFunc("PUT /api/links/{slug}", h.requireToken(h.update))
	return h.securityHeaders(mux)
}

func (h *Handler) health(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Write([]byte(`{"status":"ok"}`))
}

func (h *Handler) redirect(w http.ResponseWriter, r *http.Request) {
	link, err := h.store.Get(r.PathValue("slug"), r.Method == http.MethodGet)
	if errors.Is(err, ErrNotFound) {
		h.writeError(w, http.StatusNotFound, "unknown QR link")
		return
	}
	if err != nil {
		h.logger.Error("count redirect", "slug", r.PathValue("slug"), "error", err)
		h.writeError(w, http.StatusInternalServerError, "could not record click")
		return
	}
	destination, err := link.RedirectURL()
	if err != nil {
		h.logger.Error("build redirect", "slug", link.Slug, "error", err)
		h.writeError(w, http.StatusInternalServerError, "invalid destination")
		return
	}
	w.Header().Set("Cache-Control", "no-store, max-age=0")
	w.Header().Set("Location", destination)
	w.WriteHeader(http.StatusFound)
}

func (h *Handler) list(w http.ResponseWriter, _ *http.Request) {
	links := h.store.List()
	for i := range links {
		links[i].PublicURL = h.publicBase + "/go/" + links[i].Slug
	}
	h.writeJSON(w, http.StatusOK, map[string]any{"links": links})
}

func (h *Handler) update(w http.ResponseWriter, r *http.Request) {
	defer r.Body.Close()
	decoder := json.NewDecoder(io.LimitReader(r.Body, 16<<10))
	decoder.DisallowUnknownFields()
	var update UpdateLink
	if err := decoder.Decode(&update); err != nil {
		h.writeError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	link, err := h.store.Update(r.PathValue("slug"), update)
	if errors.Is(err, ErrNotFound) {
		h.writeError(w, http.StatusNotFound, "unknown QR link")
		return
	}
	if errors.Is(err, ErrInvalidDestination) {
		h.writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if err != nil {
		h.logger.Error("update link", "slug", r.PathValue("slug"), "error", err)
		h.writeError(w, http.StatusInternalServerError, "could not save link")
		return
	}
	link.PublicURL = h.publicBase + "/go/" + link.Slug
	h.writeJSON(w, http.StatusOK, link)
}

func (h *Handler) requireToken(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		provided := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
		if len(provided) != len(h.token) || subtle.ConstantTimeCompare([]byte(provided), []byte(h.token)) != 1 {
			w.Header().Set("WWW-Authenticate", `Bearer realm="FoodSave QR"`)
			h.writeError(w, http.StatusUnauthorized, "invalid admin token")
			return
		}
		next(w, r)
	}
}

func (h *Handler) securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "no-referrer")
		next.ServeHTTP(w, r)
	})
}

func (h *Handler) writeError(w http.ResponseWriter, status int, message string) {
	h.writeJSON(w, status, map[string]string{"error": message})
}

func (h *Handler) writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if err := json.NewEncoder(w).Encode(value); err != nil {
		h.logger.Error("encode response", "error", err)
	}
}
