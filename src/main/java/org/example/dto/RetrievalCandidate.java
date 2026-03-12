package org.example.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RetrievalCandidate {
    private String id;
    private String content;
    private String metadata;
    private double score;
    private String source;
    private double vectorScore;
    private double keywordScore;
    private double rerankScore;
}
