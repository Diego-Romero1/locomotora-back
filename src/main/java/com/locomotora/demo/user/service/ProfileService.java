package com.locomotora.demo.user.service;

import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.progress.energy.WorkoutEnergyService;
import com.locomotora.demo.routine.service.Objectives;
import com.locomotora.demo.user.dto.MeResponse;
import com.locomotora.demo.user.dto.OnboardingRequest;
import com.locomotora.demo.user.dto.OnboardingResponse;
import com.locomotora.demo.user.dto.PhotoRequest;
import com.locomotora.demo.user.dto.PhotoResponse;
import com.locomotora.demo.user.dto.PreferenceResponse;
import com.locomotora.demo.user.dto.ProfilePatchRequest;
import com.locomotora.demo.user.dto.ProfileRequest;
import com.locomotora.demo.user.dto.ProfileResponse;
import com.locomotora.demo.user.repository.GoalRepository;
import com.locomotora.demo.user.repository.ProfileRepository;
import com.locomotora.demo.user.repository.ProfileRepository.OnboardingProfileSnapshot;
import com.locomotora.demo.user.repository.ProfileRepository.UserAccount;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class ProfileService {
    private final ProfileRepository profileRepository;
    private final GoalRepository goalRepository;
    private final WorkoutEnergyService energyService;

    public ProfileService(
            ProfileRepository profileRepository, GoalRepository goalRepository, WorkoutEnergyService energyService) {
        this.profileRepository = profileRepository;
        this.goalRepository = goalRepository;
        this.energyService = energyService;
    }

    public MeResponse me() {
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);
        UserAccount account = profileRepository.findAccount(userId);
        return new MeResponse(
                account.id().toString(),
                account.name(),
                account.email(),
                account.profilePhotoUrl(),
                profileRepository.findProfile(userId),
                goalRepository.findByUserId(userId),
                findPreference(userId),
                profileRepository.findLimitations(userId),
                profileRepository.findEquipment(userId),
                CurrentUser.isAdmin()
        );
    }

    public ProfileResponse profile() {
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);
        return profileRepository.findProfile(userId);
    }

    @Transactional
    public ProfileResponse updateProfile(ProfileRequest request) {
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);

        String normalizedName = normalizeValue(request.name());
        if (normalizedName != null) {
            profileRepository.updateName(userId, normalizedName);
        }

        profileRepository.updateProfile(userId, request);
        if (request.goalType() != null) {
            replaceGoalsForOnboarding(userId, request.goalType());
        }
        if (request.preferredTrainingStyle() != null) {
            replacePreference(userId, request.preferredTrainingStyle());
        }
        if (request.equipment() != null) {
            replaceEquipment(userId, request.equipment());
        }
        if (request.limitations() != null) {
            replaceLimitations(userId, request.limitations());
        }
        return profileRepository.findProfile(userId);
    }

    public PhotoResponse updateProfilePhoto(PhotoRequest request) {
        UUID userId = CurrentUser.id();
        String profilePhotoUrl = normalizeValue(request.profilePhotoUrl());
        OnboardingRules.validatePhoto(profilePhotoUrl);
        profileRepository.updateProfilePhoto(userId, profilePhotoUrl);
        return new PhotoResponse(profilePhotoUrl);
    }

    public PhotoResponse deleteProfilePhoto() {
        profileRepository.deleteProfilePhoto(CurrentUser.id());
        return new PhotoResponse(null);
    }

    public OnboardingResponse onboarding() {
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);
        return buildOnboardingResponse(userId);
    }

    /** Edicion por secciones desde Perfil: guarda solo lo que vino y completa el perfil si ya esta todo. */
    @Transactional
    public OnboardingResponse patchProfile(ProfilePatchRequest request) {
        OnboardingRules.validate(request);
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);

        if (request.name() != null) {
            profileRepository.updateName(userId, request.name().trim());
        }
        java.util.LinkedHashMap<String, Object> columns = new java.util.LinkedHashMap<>();
        putIfPresent(columns, "experience_level", OnboardingRules.upper(request.experienceLevel()));
        putIfPresent(columns, "training_days_per_week", request.trainingDaysPerWeek());
        putIfPresent(columns, "session_duration_minutes", request.sessionDurationMinutes());
        putIfPresent(columns, "height_cm", request.heightCm());
        putIfPresent(columns, "weight_kg", request.weightKg());
        putIfPresent(columns, "birth_date", request.birthDate());
        putIfPresent(columns, "sex", OnboardingRules.upper(request.sex()));
        putIfPresent(columns, "activity_level", OnboardingRules.upper(request.activityLevel()));
        putIfPresent(columns, "training_location", OnboardingRules.upper(request.trainingLocation()));
        putIfPresent(columns, "training_focus", OnboardingRules.upper(request.trainingFocus()));
        if (request.healthFlags() != null) {
            columns.put("health_flags", com.locomotora.demo.common.JsonCodes.toArray(OnboardingRules.normalizedCodes(request.healthFlags())));
        }
        if (request.dietaryPreferences() != null) {
            columns.put("dietary_preferences", ProfileRepository.writeStringList(request.dietaryPreferences().stream()
                    .map(String::trim).filter(value -> !value.isEmpty()).distinct().toList()));
        }
        if (request.medicalNotes() != null) {
            columns.put("medical_notes", normalizeValue(request.medicalNotes()));
        }
        profileRepository.patchProfile(userId, columns);

        if (request.weightKg() != null) {
            profileRepository.insertWeightIfChanged(userId, request.weightKg());
        }
        if (request.weightKg() != null || request.heightCm() != null || request.birthDate() != null
                || request.sex() != null) {
            // Las sesiones calculadas sin peso o sin perfil completo se recalculan con los datos nuevos.
            energyService.refreshIncomplete(userId);
        }
        if (request.goalType() != null) {
            replaceGoalsForOnboarding(userId, Objectives.canonicalOrRaw(request.goalType()));
        }
        if (request.preferredTrainingStyle() != null) {
            replacePreference(userId, OnboardingRules.upper(normalizeValue(request.preferredTrainingStyle())));
        }
        if (request.equipment() != null) {
            replaceEquipment(userId, OnboardingRules.normalizedCodes(request.equipment()));
        }
        if (request.limitations() != null) {
            replaceLimitations(userId, request.limitations().stream()
                    .map(item -> new OnboardingRequest.LimitationItem(OnboardingRules.upper(item.limitationType()), item.notes()))
                    .toList());
        }

        OnboardingProfileSnapshot updated = profileRepository.findOnboardingProfile(userId);
        if (!updated.onboardingCompleted() && OnboardingRules.isComplete(updated,
                goalRepository.findPrimaryGoal(userId) != null, !profileRepository.findEquipment(userId).isEmpty())) {
            profileRepository.markOnboardingCompleted(userId);
        }
        return buildOnboardingResponse(userId);
    }

    private static void putIfPresent(java.util.Map<String, Object> columns, String column, Object value) {
        if (value != null) {
            columns.put(column, value);
        }
    }

    @Transactional
    public OnboardingResponse skipOnboarding() {
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);
        profileRepository.markOnboardingSkipped(userId);
        return buildOnboardingResponse(userId);
    }

    @Transactional
    public OnboardingResponse updateOnboarding(OnboardingRequest request) {
        OnboardingRules.validate(request);
        UUID userId = CurrentUser.id();
        profileRepository.ensureProfile(userId);
        profileRepository.updateOnboardingProfile(userId, new ProfileRepository.OnboardingProfileUpdate(
                request.heightCm(),
                request.weightKg(),
                OnboardingRules.upper(request.experienceLevel()),
                request.trainingDaysPerWeek(),
                request.sessionDurationMinutes(),
                request.birthDate(),
                OnboardingRules.upper(normalizeValue(request.sex())),
                OnboardingRules.upper(normalizeValue(request.activityLevel())),
                OnboardingRules.upper(normalizeValue(request.trainingLocation())),
                OnboardingRules.normalizedCodes(request.healthFlags())
        ));
        if (request.trainingFocus() != null) {
            java.util.LinkedHashMap<String, Object> focus = new java.util.LinkedHashMap<>();
            focus.put("training_focus", OnboardingRules.upper(request.trainingFocus()));
            profileRepository.patchProfile(userId, focus);
        }
        profileRepository.insertInitialWeight(userId, request.weightKg());
        energyService.refreshIncomplete(userId);
        replaceGoalsForOnboarding(userId, Objectives.canonicalOrRaw(request.goalType()));
        replacePreference(userId, OnboardingRules.upper(normalizeValue(request.preferredTrainingStyle())));
        replaceEquipment(userId, OnboardingRules.normalizedCodes(request.equipment()));
        replaceLimitations(userId, request.limitations() == null ? List.of() : request.limitations().stream()
                .map(item -> new OnboardingRequest.LimitationItem(OnboardingRules.upper(item.limitationType()), item.notes()))
                .toList());
        return buildOnboardingResponse(userId);
    }

    private OnboardingResponse buildOnboardingResponse(UUID userId) {
        OnboardingProfileSnapshot profile = profileRepository.findOnboardingProfile(userId);
        return new OnboardingResponse(
                goalRepository.findPrimaryGoal(userId),
                profile.experienceLevel(),
                profile.trainingDaysPerWeek(),
                profile.sessionDurationMinutes(),
                profile.heightCm(),
                profile.weightKg(),
                profileRepository.findPreferredTrainingStyle(userId),
                profileRepository.findEquipment(userId),
                profileRepository.findLimitations(userId),
                profile.onboardingCompleted(),
                profile.birthDate() == null ? null : profile.birthDate().toString(),
                OnboardingRules.ageOf(profile.birthDate(), LocalDate.now()),
                profile.sex(),
                profile.activityLevel(),
                profile.trainingLocation(),
                profile.healthFlags(),
                profile.onboardingSkipped(),
                profile.dietaryPreferences(),
                profile.medicalNotes(),
                profile.trainingFocus()
        );
    }

    private PreferenceResponse findPreference(UUID userId) {
        String preferredTrainingStyle = profileRepository.findPreferredTrainingStyle(userId);
        return preferredTrainingStyle == null ? null : new PreferenceResponse(preferredTrainingStyle);
    }

    private void replaceGoalsForOnboarding(UUID userId, String goalType) {
        goalRepository.deleteByUserId(userId);
        String normalizedGoalType = normalizeValue(goalType);
        if (StringUtils.hasText(normalizedGoalType)) {
            goalRepository.insertPrimaryActive(userId, normalizedGoalType);
        }
    }

    private void replacePreference(UUID userId, String preferredTrainingStyle) {
        profileRepository.deletePreference(userId);
        String normalizedTrainingStyle = normalizeValue(preferredTrainingStyle);
        if (StringUtils.hasText(normalizedTrainingStyle)) {
            profileRepository.replacePreference(userId, normalizedTrainingStyle);
        }
    }

    private void replaceEquipment(UUID userId, List<String> equipment) {
        profileRepository.deleteEquipment(userId);
        if (equipment == null) {
            return;
        }
        for (String entry : equipment) {
            String normalizedEquipment = normalizeValue(entry);
            if (StringUtils.hasText(normalizedEquipment)) {
                profileRepository.insertEquipment(userId, normalizedEquipment);
            }
        }
    }

    private void replaceLimitations(UUID userId, List<OnboardingRequest.LimitationItem> limitations) {
        profileRepository.deleteLimitations(userId);
        if (limitations == null) {
            return;
        }
        for (OnboardingRequest.LimitationItem limitation : limitations) {
            if (limitation == null) {
                continue;
            }
            String limitationType = normalizeValue(limitation.limitationType());
            if (StringUtils.hasText(limitationType)) {
                profileRepository.insertLimitation(userId, limitationType, normalizeValue(limitation.notes()));
            }
        }
    }

    private String normalizeValue(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
