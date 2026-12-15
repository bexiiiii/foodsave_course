package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"foodsave.kz/qr/internal/app"
)

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, nil))
	token := os.Getenv("QR_ADMIN_TOKEN")
	if len(token) < 20 {
		logger.Error("QR_ADMIN_TOKEN must contain at least 20 characters")
		os.Exit(1)
	}

	dataFile := env("QR_DATA_FILE", "./data/links.json")
	store, err := app.NewFileStore(dataFile, env("QR_DEFAULT_TARGET_URL", "https://foodsave.kz"))
	if err != nil {
		logger.Error("open store", "error", err)
		os.Exit(1)
	}

	handler := app.NewHandler(store, token, env("QR_PUBLIC_BASE_URL", "http://localhost:8098"), logger)
	server := &http.Server{
		Addr:              ":" + env("QR_PORT", "8098"),
		Handler:           handler,
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      10 * time.Second,
		IdleTimeout:       60 * time.Second,
	}

	stopped := make(chan os.Signal, 1)
	signal.Notify(stopped, syscall.SIGINT, syscall.SIGTERM)
	go func() {
		logger.Info("qr api started", "address", server.Addr)
		if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			logger.Error("serve", "error", err)
			os.Exit(1)
		}
	}()

	<-stopped
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := server.Shutdown(ctx); err != nil {
		logger.Error("shutdown", "error", err)
	}
}

func env(key, fallback string) string {
	if value := os.Getenv(key); value != "" {
		return value
	}
	return fallback
}
