/*
* AMRIT – Accessible Medical Records via Integrated Technologies
* Integrated EHR (Electronic Health Records) Solution
*
* Copyright (C) "Piramal Swasthya Management and Research Institute"
*
* This file is part of AMRIT.
*
* This program is free software: you can redistribute it and/or modify
* it under the terms of the GNU General Public License as published by
* the Free Software Foundation, either version 3 of the License, or
* (at your option) any later version.
*
* This program is distributed in the hope that it will be useful,
* but WITHOUT ANY WARRANTY; without even the implied warranty of
* MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
* GNU General Public License for more details.
*
* You should have received a copy of the GNU General Public License
* along with this program.  If not, see https://www.gnu.org/licenses/.
*
/*
* AMRIT – Accessible Medical Records via Integrated Technologies
*/
package com.iemr.flw.dto.iemr;

import lombok.Data;

@Data
public class VhncFormDTO {
    private int id;
    private String vhncDate;
    private String place;
    private Integer noOfBeneficiariesAttended;
    private String image1;
    private String image2;
    private String villageName;
    private Integer anm;
    private Integer aww;
    private Integer noOfPragnentWoment;
    private Integer noOfLactingMother;
    private Integer noOfCommittee;
    private Boolean followupPrevius;

}