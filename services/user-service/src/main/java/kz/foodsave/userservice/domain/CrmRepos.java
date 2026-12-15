package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class CrmRepos {

    private CrmRepos() {}

    public interface UserTagRepo extends JpaRepository<UserTag, UUID> {
        List<UserTag> findByUserId(UUID userId);
        Optional<UserTag> findByUserIdAndTag(UUID userId, String tag);
        void deleteByUserIdAndTag(UUID userId, String tag);
    }

    public interface UserNoteRepo extends JpaRepository<UserNote, UUID> {
        List<UserNote> findByUserIdOrderByCreatedAtDesc(UUID userId);
    }
}
