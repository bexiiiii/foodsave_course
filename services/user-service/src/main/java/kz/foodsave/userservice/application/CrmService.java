package kz.foodsave.userservice.application;

import kz.foodsave.userservice.domain.CrmRepos.UserNoteRepo;
import kz.foodsave.userservice.domain.CrmRepos.UserTagRepo;
import kz.foodsave.userservice.domain.UserNote;
import kz.foodsave.userservice.domain.UserTag;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** CRM / Customer 360 (screen 119): теги и заметки менеджера. */
@Service
@Transactional
public class CrmService {

    private final UserTagRepo tags;
    private final UserNoteRepo notes;

    public CrmService(UserTagRepo tags, UserNoteRepo notes) {
        this.tags = tags;
        this.notes = notes;
    }

    @Transactional(readOnly = true)
    public List<UserTag> tagsOf(UUID userId) {
        return tags.findByUserId(userId);
    }

    public UserTag addTag(UUID userId, String tag, String tagType, UUID by) {
        return tags.findByUserIdAndTag(userId, tag)
                .orElseGet(() -> tags.save(new UserTag(userId, tag, tagType, by)));
    }

    public void removeTag(UUID userId, String tag) {
        tags.deleteByUserIdAndTag(userId, tag);
    }

    @Transactional(readOnly = true)
    public List<UserNote> notesOf(UUID userId) {
        return notes.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public UserNote addNote(UUID userId, String note, UUID authorId) {
        return notes.save(new UserNote(userId, note, authorId));
    }
}
