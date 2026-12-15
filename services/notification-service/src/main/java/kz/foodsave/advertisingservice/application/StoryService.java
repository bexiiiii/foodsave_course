package kz.foodsave.advertisingservice.application;

import kz.foodsave.advertisingservice.domain.Story;
import kz.foodsave.advertisingservice.domain.StoryRepos;
import kz.foodsave.advertisingservice.domain.StoryView;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class StoryService {

    private final StoryRepos.StoryRepo stories;
    private final StoryRepos.StoryViewRepo views;

    public StoryService(StoryRepos.StoryRepo stories, StoryRepos.StoryViewRepo views) {
        this.stories = stories;
        this.views = views;
    }

    @Transactional(readOnly = true)
    public List<Story> feed(String locale, UUID cityId) {
        return stories.activeFeed(locale, cityId, Instant.now());
    }

    public Story create(UUID partnerId, String title, String mediaUrl, Story.MediaType type,
                        Instant startsAt, Instant endsAt, UUID createdBy,
                        String subtitle, String ctaText, String deepLink,
                        String locale, UUID cityId, Integer sortOrder) {
        if (endsAt.isBefore(startsAt)) {
            throw new FoodSaveException("BAD_REQUEST", "ends_at must be after starts_at");
        }
        Story s = new Story(partnerId, title, mediaUrl, type, startsAt, endsAt, createdBy);
        s.edit(null, subtitle, null, ctaText, deepLink, null, null, null, sortOrder);
        s.setLocale(locale);
        s.setCityId(cityId);
        return stories.save(s);
    }

    public Story edit(UUID id, String title, String subtitle, String mediaUrl, String ctaText,
                      String deepLink, UUID cityId, Instant startsAt, Instant endsAt,
                      Integer sortOrder) {
        return edit(id, title, subtitle, mediaUrl, ctaText, deepLink, cityId, false,
                startsAt, endsAt, sortOrder, null);
    }

    public Story edit(UUID id, String title, String subtitle, String mediaUrl, String ctaText,
                      String deepLink, UUID cityId, boolean clearCity, Instant startsAt, Instant endsAt,
                      Integer sortOrder, String locale) {
        Story s = byId(id);
        s.edit(title, subtitle, mediaUrl, ctaText, deepLink, cityId, clearCity, startsAt, endsAt, sortOrder);
        if (locale != null) s.setLocale(locale.isBlank() ? null : locale);
        return s;
    }

    public Story activate(UUID id) { Story s = byId(id); s.activate(); return s; }
    public Story pause(UUID id)    { Story s = byId(id); s.pause();    return s; }
    public Story end(UUID id)      { Story s = byId(id); s.end();      return s; }

    public Story reject(UUID id, String note) {
        Story s = byId(id);
        s.reject(note);
        return s;
    }

    public void trackView(UUID storyId, UUID userId) {
        Story s = byId(storyId);
        s.incrementView();
        views.save(new StoryView(storyId, userId, StoryView.EventType.VIEW));
    }

    public void trackClick(UUID storyId, UUID userId) {
        Story s = byId(storyId);
        s.incrementClick();
        views.save(new StoryView(storyId, userId, StoryView.EventType.CLICK));
    }

    @Transactional(readOnly = true)
    public List<Story> byPartner(UUID partnerId) {
        return stories.findByPartnerIdOrderByCreatedAtDesc(partnerId);
    }

    @Transactional(readOnly = true)
    public List<Story> pendingModeration() {
        return stories.findByStatusOrderByCreatedAtDesc(Story.Status.PENDING_MODERATION);
    }

    @Transactional(readOnly = true)
    public List<Story> listForAdmin() {
        return stories.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public Story byId(UUID id) {
        return stories.findById(id).orElseThrow(() -> new NotFoundException("Story", id.toString()));
    }
}
