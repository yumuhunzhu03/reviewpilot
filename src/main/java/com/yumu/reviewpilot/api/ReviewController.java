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
        ReviewJob job = service.submitLocalDiff(request.sourceRef(), request.diffText(),Boolean.TRUE.equals(request.useModel()));
        return service.detail(job.getId());
    }

    @PostMapping("/github-pr")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewJobResponse submitGitHubPullRequest(@Valid @RequestBody CreateGitHubPrReviewRequest request) {
        ReviewJob job = service.submitGitHubPullRequest(request.pullRequestUrl());
        return service.detail(job.getId());
    }

    @GetMapping("/{id}")
    public ReviewJobResponse getJob(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/{id}/writeback")
    public ReviewJobResponse writeback(@PathVariable UUID id) {
        writebackService.writeback(id);return service.detail(id);
    }

    @PostMapping("/{id}/retry-model")
    public ReviewJobResponse retryModel(@PathVariable UUID id){service.retryModel(id);return service.detail(id);}
    @PostMapping("/{id}/archive")
    public ReviewJobResponse archive(@PathVariable UUID id){service.archive(id);return service.detail(id);}

    @GetMapping
    public Page<ReviewJobSummary> listJobs(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return service.listJobs(pageable);
    }
}
