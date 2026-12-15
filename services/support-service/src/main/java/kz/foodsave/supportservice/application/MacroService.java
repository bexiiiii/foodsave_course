package kz.foodsave.supportservice.application;

import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.supportservice.domain.SupportAudit;
import kz.foodsave.supportservice.domain.SupportAuditRepository;
import kz.foodsave.supportservice.domain.SupportMacro;
import kz.foodsave.supportservice.domain.SupportMacroRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Шаблоны ответов поддержки: CRUD для админки, каждое изменение — в аудит. */
@Service
public class MacroService {

    private final SupportMacroRepository macros;
    private final SupportAuditRepository audit;

    public MacroService(SupportMacroRepository macros, SupportAuditRepository audit) {
        this.macros = macros;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<SupportMacro> list() {
        return macros.findAllByOrderByCategoryAscTitleAsc();
    }

    @Transactional(readOnly = true)
    public SupportMacro get(UUID id) {
        return macros.findById(id).orElseThrow(() -> new NotFoundException("Macro", id.toString()));
    }

    @Transactional
    public SupportMacro create(String title, String body, String category, UUID adminId, String role) {
        SupportMacro m = macros.save(new SupportMacro(title.trim(), body, blankToNull(category), adminId));
        audit.save(new SupportAudit(adminId, role, "MACRO_CREATE", "MACRO", m.getId(), m.getTitle()));
        return m;
    }

    @Transactional
    public SupportMacro update(UUID id, String title, String body, String category, UUID adminId, String role) {
        SupportMacro m = get(id);
        m.update(title.trim(), body, blankToNull(category));
        audit.save(new SupportAudit(adminId, role, "MACRO_UPDATE", "MACRO", id, m.getTitle()));
        return m;
    }

    @Transactional
    public void delete(UUID id, UUID adminId, String role) {
        SupportMacro m = get(id);
        macros.delete(m);
        audit.save(new SupportAudit(adminId, role, "MACRO_DELETE", "MACRO", id, m.getTitle()));
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
