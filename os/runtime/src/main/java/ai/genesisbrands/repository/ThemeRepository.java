package ai.genesisbrands.repository;

import ai.genesisbrands.model.Theme;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface ThemeRepository extends JpaRepository<Theme, String> {

    // Declared query methods are not transactional by default (only the inherited CRUD ones are),
    // and Postgres refuses to read the logo/favicon large objects in auto-commit mode.
    @Transactional(readOnly = true)
    Optional<Theme> findByActiveTrue();

    @Transactional(readOnly = true)
    Optional<Theme> findByKindAndOwnerRef(Theme.Kind kind, String ownerRef);

    @Modifying
    @Query("UPDATE Theme t SET t.active = false")
    void deactivateAll();

    /**
     * Deactivates every theme but one. Activation must use this, not {@link #deactivateAll()}: a bulk
     * update bypasses the persistence context, so re-activating the already-active theme would clear
     * it in the database while its managed entity still reads active, and no UPDATE would restore it.
     */
    @Modifying
    @Query("UPDATE Theme t SET t.active = false WHERE t.id <> :id")
    void deactivateAllExcept(@org.springframework.data.repository.query.Param("id") String id);
}
