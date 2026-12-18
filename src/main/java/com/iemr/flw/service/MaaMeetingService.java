package com.iemr.flw.service;

import com.iemr.flw.service.impl.IncentiveDocService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.flw.domain.iemr.*;
import com.iemr.flw.dto.identity.GetBenRequestHandler;
import com.iemr.flw.dto.iemr.MaaMeetingRequestDTO;
import com.iemr.flw.dto.iemr.MaaMeetingResponseDTO;
import com.iemr.flw.masterEnum.GroupName;
import com.iemr.flw.repo.iemr.*;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class MaaMeetingService {
    @Autowired
    private IncentivesRepo incentivesRepo;

    @Autowired
    private UserServiceRoleRepo userRepo;

    @Autowired
    private IncentiveRecordRepo recordRepo;
    private final MaaMeetingRepository repository;
    private final ObjectMapper objectMapper;

    @Autowired
    private IncentivePendingActivityRepository incentivePendingActivityRepository;

    public MaaMeetingService(MaaMeetingRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public MaaMeeting saveMeeting(MaaMeetingRequestDTO req) throws Exception {
        MaaMeeting meeting = new MaaMeeting();
        meeting.setMeetingDate(req.getMeetingDate());
        meeting.setPlace(req.getPlace());
        meeting.setParticipants(req.getParticipants());
        meeting.setAshaId(req.getAshaId());
        meeting.setNoOfLactingMother(req.getNoOfLactingMother());
        meeting.setNoOfPragnentWomen(req.getNoOfPragnentWomen());
        meeting.setVillageName(req.getVillageName());
        meeting.setMitaninActivityCheckList(req.getMitaninActivityCheckList());

        meeting.setCreatedBy(req.getCreatedBY());

        // Convert meeting images to Base64 JSON
        if (req.getMeetingImages() != null && req.getMeetingImages().length > 0) {
            List<String> base64Images = Arrays.stream(req.getMeetingImages())
                    .filter(file -> !file.isEmpty())
                    .map(file -> {
                        try {
                            return Base64.getEncoder().encodeToString(file.getBytes());
                        } catch (IOException e) {
                            throw new RuntimeException("Error converting image to Base64", e);
                        }
                    })
                    .collect(Collectors.toList());

            String imagesJson = objectMapper.writeValueAsString(base64Images);
            meeting.setMeetingImagesJson(imagesJson);
        }

        checkAndAddIncentive(meeting);


        return repository.save(meeting);
    }

    public MaaMeeting updateMeeting(MaaMeetingRequestDTO req) throws JsonProcessingException {
        MaaMeeting existingMeeting = repository.findById(req.getId())
                .orElseThrow(() -> new EntityNotFoundException("Meeting not found: " + req.getId()));

        // ✅ NULL CHECK
        if (req.getMeetingDate() != null) {
            existingMeeting.setMeetingDate(req.getMeetingDate());
        }
        if (req.getPlace() != null) {
            existingMeeting.setPlace(req.getPlace());
        }
        if (req.getParticipants() != null) {
            existingMeeting.setParticipants(req.getParticipants());
        }
        if (req.getAshaId() != null) {
            existingMeeting.setAshaId(req.getAshaId());
        }
        if (req.getCreatedBY() != null) {  // ✅ Typo fixed: CreatedBY → CreatedBy
            existingMeeting.setCreatedBy(req.getCreatedBY());
        }

        // Images - only if provided
        if (req.getMeetingImages() != null && req.getMeetingImages().length > 0) {
            List<String> base64Images = Arrays.stream(req.getMeetingImages())
                    .filter(file -> file != null && !file.isEmpty())
                    .map(this::convertToBase64)
                    .collect(Collectors.toList());
            existingMeeting.setMeetingImagesJson(objectMapper.writeValueAsString(base64Images));
        }

        checkAndAddIncentive(existingMeeting);

        return repository.save(existingMeeting);
    }

    public MaaMeeting updateMeetingFromFileUpload(MaaMeetingRequestDTO req, Long incentiveRecordId) throws JsonProcessingException {
        MaaMeeting existingMeeting = repository.findById(req.getId())
                .orElseThrow(() -> new EntityNotFoundException("Meeting not found: " + req.getId()));

        // ✅ NULL CHECK
        if (req.getMeetingDate() != null) {
            existingMeeting.setMeetingDate(req.getMeetingDate());
        }
        if (req.getPlace() != null) {
            existingMeeting.setPlace(req.getPlace());
        }
        if (req.getParticipants() != null) {
            existingMeeting.setParticipants(req.getParticipants());
        }
        if (req.getAshaId() != null) {
            existingMeeting.setAshaId(req.getAshaId());
        }
        if (req.getCreatedBY() != null) {  // ✅ Typo fixed: CreatedBY → CreatedBy
            existingMeeting.setCreatedBy(req.getCreatedBY());
        }

        // Images - only if provided
        if (req.getMeetingImages() != null && req.getMeetingImages().length > 0) {
            List<String> base64Images = Arrays.stream(req.getMeetingImages())
                    .filter(file -> file != null && !file.isEmpty())
                    .map(this::convertToBase64)
                    .collect(Collectors.toList());
            existingMeeting.setMeetingImagesJson(objectMapper.writeValueAsString(base64Images));
        }

        if (existingMeeting.getMeetingImagesJson() != null) {
            checkAndUpdateIncentive(incentiveRecordId);

        }
        MaaMeeting saved = repository.save(existingMeeting);
        // copy the uploaded photos to the incentive (sent to the SSD portal) and set isEligible
        IncentiveDocService.syncAfterCommit(incentiveRecordId);
        return saved;
    }


    private String convertToBase64(MultipartFile file) {
        try {
            return Base64.getEncoder().encodeToString(file.getBytes());
        } catch (IOException e) {
            throw new RuntimeException("Failed to convert image to Base64: " + file.getOriginalFilename(), e);
        }
    }


    public List<MaaMeetingResponseDTO> getAllMeetings(GetBenRequestHandler getBenRequestHandler) throws Exception {
        List<MaaMeeting> meetings = repository.findByAshaId(getBenRequestHandler.getAshaId());

        return meetings.stream().map(meeting -> {
            MaaMeetingResponseDTO dto = new MaaMeetingResponseDTO();
            dto.setId(meeting.getId());
            dto.setMeetingDate(meeting.getMeetingDate());
            dto.setPlace(meeting.getPlace());
            dto.setParticipants(meeting.getParticipants());
            dto.setAshaId(meeting.getAshaId());
            dto.setVillageName(meeting.getVillageName());
            dto.setNoOfLactingMother(String.valueOf(meeting.getNoOfLactingMother()));
            dto.setNoOfPragnentWomen(String.valueOf(meeting.getNoOfPragnentWomen()));
            dto.setMitaninActivityCheckList(meeting.getMitaninActivityCheckList());
            dto.setCreatedBy(meeting.getCreatedBy());

            try {
                if (meeting.getMeetingImagesJson() != null) {
                    List<String> base64Images = objectMapper.readValue(
                            meeting.getMeetingImagesJson(),
                            new TypeReference<List<String>>() {
                            }
                    );

                    dto.setMeetingImages(base64Images);
                } else {
                    dto.setMeetingImages(List.of());
                }
            } catch (Exception e) {
                dto.setMeetingImages(List.of());
            }

            return dto;
        }).collect(Collectors.toList());
    }

    private void updatePendingActivity(Integer userId, Long recordId, Long activityId, Long mIncentiveId) {
        IncentivePendingActivity incentivePendingActivity = new IncentivePendingActivity();
        incentivePendingActivity.setActivityId(activityId);
        incentivePendingActivity.setRecordId(recordId);
        incentivePendingActivity.setUserId(userId);
        incentivePendingActivity.setMincentiveId(mIncentiveId);
        if (incentivePendingActivity != null) {
            incentivePendingActivityRepository.save(incentivePendingActivity);
        }

    }

    private void checkAndUpdateIncentive(Long incentiveId) {
        updateIncentive(incentiveId);
    }

    private void checkAndAddIncentive(MaaMeeting meeting) {
        IncentiveActivity incentiveActivityAM = incentivesRepo.findIncentiveMasterByNameAndGroup("MAA_QUARTERLY_MEETING", GroupName.CHILD_HEALTH.getDisplayName());
        IncentiveActivity incentiveActivityCH = incentivesRepo.findIncentiveMasterByNameAndGroup("MAA_QUARTERLY_MEETING", GroupName.ACTIVITY.getDisplayName());
        if (incentiveActivityAM != null) {
            addIncentive(incentiveActivityAM, meeting);
        }
        if (incentiveActivityCH != null) {
            addIncentive(incentiveActivityCH, meeting);

        }

    }

    private void addIncentive(IncentiveActivity incentiveActivity, MaaMeeting meeting) {
        IncentiveActivityRecord record = recordRepo
                .findRecordByActivityIdCreatedDateBenId(incentiveActivity.getId(), Timestamp.valueOf(meeting.getMeetingDate().atStartOfDay()), 0L, meeting.getAshaId());

        if (record == null) {
            record = new IncentiveActivityRecord();
            record.setActivityId(incentiveActivity.getId());
            record.setCreatedDate(Timestamp.valueOf(meeting.getMeetingDate().atStartOfDay()));
            record.setCreatedBy(meeting.getCreatedBy());
            record.setStartDate(Timestamp.valueOf(meeting.getMeetingDate().atStartOfDay()));
            record.setEndDate(Timestamp.valueOf(meeting.getMeetingDate().atStartOfDay()));
            record.setUpdatedDate(Timestamp.valueOf(meeting.getMeetingDate().atStartOfDay()));
            record.setUpdatedBy(meeting.getCreatedBy());
            record.setBenId(0L);
            record.setAshaId(meeting.getAshaId());
            record.setAmount(Long.valueOf(incentiveActivity.getRate()));
            record.setIsEligible(true);
            recordRepo.save(record);


//            if (meeting.getMeetingImagesJson() != null) {
//                record.setIsEligible(true);
//                recordRepo.save(record);
//
//            } else {
//                record.setIsEligible(false);
//                IncentiveActivityRecord activityRecord = recordRepo.save(record);
//                if (activityRecord != null) {
//                    updatePendingActivity(meeting.getAshaId(), meeting.getId(), activityRecord.getId(), incentiveActivity.getId());
//
//                }
//
//            }
        }

    }

    private void updateIncentive(Long id) {

        Optional<IncentiveActivityRecord> optionalRecord = recordRepo.findById(id);

        if (optionalRecord.isPresent()) {
            IncentiveActivityRecord record = optionalRecord.get();
            record.setIsEligible(true);
            recordRepo.save(record);
        }
    }


}
