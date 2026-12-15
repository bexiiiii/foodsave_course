package app

import (
	"net/url"
	"strings"
	"time"
)

type Link struct {
	Slug          string     `json:"slug"`
	Name          string     `json:"name"`
	Destination   string     `json:"destination"`
	UTMSource     string     `json:"utm_source"`
	UTMMedium     string     `json:"utm_medium"`
	UTMCampaign   string     `json:"utm_campaign"`
	Clicks        uint64     `json:"clicks"`
	LastClickedAt *time.Time `json:"last_clicked_at,omitempty"`
	UpdatedAt     time.Time  `json:"updated_at"`
	PublicURL     string     `json:"public_url,omitempty"`
}

type UpdateLink struct {
	Destination string `json:"destination"`
	UTMSource   string `json:"utm_source"`
	UTMMedium   string `json:"utm_medium"`
	UTMCampaign string `json:"utm_campaign"`
}

func (u UpdateLink) Validate() error {
	parsed, err := url.ParseRequestURI(strings.TrimSpace(u.Destination))
	if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.User != nil {
		return ErrInvalidDestination
	}
	if len(u.Destination) > 2048 || len(u.UTMSource) > 100 || len(u.UTMMedium) > 100 || len(u.UTMCampaign) > 100 {
		return ErrInvalidDestination
	}
	return nil
}

func (l Link) RedirectURL() (string, error) {
	parsed, err := url.Parse(l.Destination)
	if err != nil {
		return "", err
	}
	query := parsed.Query()
	setQuery(query, "utm_source", l.UTMSource)
	setQuery(query, "utm_medium", l.UTMMedium)
	setQuery(query, "utm_campaign", l.UTMCampaign)
	parsed.RawQuery = query.Encode()
	return parsed.String(), nil
}

func setQuery(values url.Values, key, value string) {
	if strings.TrimSpace(value) == "" {
		values.Del(key)
		return
	}
	values.Set(key, value)
}
