package app

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

var (
	ErrNotFound           = errors.New("link not found")
	ErrInvalidDestination = errors.New("destination must be a valid http(s) URL")
)

type Store interface {
	List() []Link
	Get(slug string, countClick bool) (Link, error)
	Update(slug string, update UpdateLink) (Link, error)
}

type FileStore struct {
	mu    sync.RWMutex
	path  string
	links map[string]Link
	now   func() time.Time
}

func NewFileStore(path, defaultTarget string) (*FileStore, error) {
	store := &FileStore{path: path, links: map[string]Link{}, now: time.Now}
	if err := store.load(defaultTarget); err != nil {
		return nil, err
	}
	return store, nil
}

func (s *FileStore) load(defaultTarget string) error {
	contents, err := os.ReadFile(s.path)
	if err == nil {
		if err := json.Unmarshal(contents, &s.links); err != nil {
			return fmt.Errorf("decode %s: %w", s.path, err)
		}
		return nil
	}
	if !errors.Is(err, os.ErrNotExist) {
		return err
	}

	now := s.now().UTC()
	for slug, name := range map[string]string{
		"tshirt": "T-shirt",
		"stand":  "Stand",
		"b2c":    "B2C",
		"b2b":    "B2B",
		"social": "Social",
	} {
		s.links[slug] = Link{
			Slug: slug, Name: name, Destination: defaultTarget,
			UTMSource: "qr", UTMMedium: "offline", UTMCampaign: slug, UpdatedAt: now,
		}
	}
	return s.persistLocked()
}

func (s *FileStore) List() []Link {
	s.mu.RLock()
	defer s.mu.RUnlock()
	links := make([]Link, 0, len(s.links))
	for _, link := range s.links {
		links = append(links, link)
	}
	sort.Slice(links, func(i, j int) bool { return links[i].Slug < links[j].Slug })
	return links
}

func (s *FileStore) Get(slug string, countClick bool) (Link, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	link, ok := s.links[strings.ToLower(slug)]
	if !ok {
		return Link{}, ErrNotFound
	}
	if countClick {
		now := s.now().UTC()
		link.Clicks++
		link.LastClickedAt = &now
		s.links[link.Slug] = link
		if err := s.persistLocked(); err != nil {
			return Link{}, err
		}
	}
	return link, nil
}

func (s *FileStore) Update(slug string, update UpdateLink) (Link, error) {
	if err := update.Validate(); err != nil {
		return Link{}, err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	link, ok := s.links[strings.ToLower(slug)]
	if !ok {
		return Link{}, ErrNotFound
	}
	link.Destination = strings.TrimSpace(update.Destination)
	link.UTMSource = strings.TrimSpace(update.UTMSource)
	link.UTMMedium = strings.TrimSpace(update.UTMMedium)
	link.UTMCampaign = strings.TrimSpace(update.UTMCampaign)
	link.UpdatedAt = s.now().UTC()
	s.links[link.Slug] = link
	if err := s.persistLocked(); err != nil {
		return Link{}, err
	}
	return link, nil
}

func (s *FileStore) persistLocked() error {
	if err := os.MkdirAll(filepath.Dir(s.path), 0o750); err != nil {
		return err
	}
	contents, err := json.MarshalIndent(s.links, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(s.path), ".links-*.json")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	defer os.Remove(tmpName)
	if err := tmp.Chmod(0o600); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.Write(contents); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmpName, s.path)
}
