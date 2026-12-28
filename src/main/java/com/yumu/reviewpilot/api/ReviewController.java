package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.domain.ReviewJob;
import com.yumu.reviewpilot.service.ReviewJobService;
import com.yumu.reviewpilot.service.WritebackService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {

    private final ReviewJobService service;
    private final WritebackService writebackService;

    public ReviewController(ReviewJobService service, WritebackService writebackService) {
        this.service = service;
        this.writebackService = writebackService;
    }

    @PostMapping("/local-diff")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewJobResponse submitLocalDiff(@Valid @RequestBody CreateLocalDiffReviewRequest request) {
        ReviewJob job = service.submitLocalDiff(request.sourceRef(), request.diffText());
        return ReviewJobResponse.from(job, service.getFiles(job.getId()), service.getFindings(job.getId()), service.getLlmCallLog(job.getId()));
    }

    @PostMapping("/github-pr")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewJobResponse submitGitHubPullRequest(@Valid @RequestBody CreateGitHubPrReviewRequest request) {
        ReviewJob job = service.submitGitHubPullRequest(request.pullRequestUrl());
        return ReviewJobResponse.from(job, service.getFiles(job.getId()), service.getFindings(job.getId()), service.getLlmCallLog(job.getId()));
    }

    @GetMapping("/{id}")
    public ReviewJobResponse getJob(@PathVariable UUID id) {
        ReviewJob job = service.getJob(id);
        return ReviewJobResponse.from(job, service.getFiles(id), service.getFindings(id), service.getLlmCallLog(id));
    }

    @PostMapping("/{id}/writeback")
    public ReviewJobResponse writeback(@PathVariable UUID id) {
        ReviewJob job = writebackService.writeback(id);
        return ReviewJobResponse.from(job, service.getFiles(id), service.getFindings(id), service.getLlmCallLog(id));
    }

    @GetMapping
    public Page<ReviewJobResponse> listJobs(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.listJobs(pageable).map(ReviewJobResponse::summary);
    }
}
