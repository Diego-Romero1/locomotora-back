package com.locomotora.demo.routine.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.locomotora.demo.routine.template.RoutineTemplateRepository.StoredProfile;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TemplateProfileTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    private static TemplateProfile profile(String goal, String level, LocalDate birthDate, List<String> health) {
        return RoutineTemplateService.normalize(new StoredProfile(goal, level, 4, 45, "", "GLUTES", "DUMBBELLS,BARBELL",
                "BASIC_GYM", "KNEE,HIP", birthDate, health), TODAY);
    }

    @Test
    void keepsTheGoalOfTheUser() {
        assertEquals("LOSE_WEIGHT", profile("LOSE_WEIGHT", "ADVANCED", null, null).goal());
        assertEquals("IMPROVE_STRENGTH", profile("STRENGTH", "ADVANCED", null, null).goal());
        assertEquals("BUILD_MUSCLE", profile(null, "ADVANCED", null, null).goal());
    }

    @Test
    void minorsAndHealthConditionsStartOneLevelLower() {
        assertEquals("ADVANCED", profile(null, "ADVANCED", TODAY.minusYears(18), List.of()).level());
        TemplateProfile minor = profile(null, "ADVANCED", TODAY.minusYears(18).plusDays(1), List.of());
        assertEquals("INTERMEDIATE", minor.level());
        assertTrue(minor.cautious());
        assertEquals("BEGINNER", profile(null, "INTERMEDIATE", null, List.of("DIZZINESS")).level());
        assertEquals("BEGINNER", profile(null, "BEGINNER", null, List.of("DIZZINESS")).level());
    }

    @Test
    void readsPlaceZonesAndFocus() {
        TemplateProfile profile = profile(null, null, null, null);
        assertEquals("BASIC_GYM", profile.place());
        assertEquals(Set.of("KNEE", "HIP"), profile.injuredZones());
        assertTrue(profile.gluteFocus());
        assertNull(profile.preferredSplit());
    }

    @Test
    void withoutAProfileNothingIsLimited() {
        TemplateProfile empty = RoutineTemplateService.normalize(null, TODAY);
        assertNull(empty.allowedEquipment());
        assertNull(empty.sessionMinutes());
        assertEquals("FULL_GYM", empty.place());
        assertTrue(empty.trainsAtGym());
        assertFalse(empty.cautious());
    }
}
