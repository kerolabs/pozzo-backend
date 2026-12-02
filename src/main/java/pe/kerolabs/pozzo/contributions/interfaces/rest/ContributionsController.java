package pe.kerolabs.pozzo.contributions.interfaces.rest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import pe.kerolabs.pozzo.contributions.application.commandservices.ContributionCommandService;
import pe.kerolabs.pozzo.contributions.application.queryservices.ContributionQueryService;
import pe.kerolabs.pozzo.contributions.domain.model.aggregates.Contribution;
import pe.kerolabs.pozzo.contributions.domain.model.queries.GetCycleByIdQuery;
import pe.kerolabs.pozzo.contributions.domain.model.commands.AttachReceiptImageCommand;
import pe.kerolabs.pozzo.contributions.domain.model.commands.ShareContributionCommand;
import pe.kerolabs.pozzo.contributions.domain.model.queries.GetPendingReviewsQuery;
import pe.kerolabs.pozzo.contributions.domain.model.queries.GetReviewedContributionsQuery;
import pe.kerolabs.pozzo.contributions.domain.model.commands.ReopenReviewCommand;
import pe.kerolabs.pozzo.contributions.domain.model.queries.GetReceiptImageQuery;
import pe.kerolabs.pozzo.contributions.domain.model.queries.GetVerifiedContributionQuery;
import pe.kerolabs.pozzo.contributions.infrastructure.links.VerifiedContributionLinkBuilder;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.ContributionResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.ContributionShareLinkResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.ReceiptImageResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.RegisterCashContributionResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.RegisterContributionResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.RegisterCoverageResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.ReviewContributionResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.resources.VerifiedContributionResource;
import pe.kerolabs.pozzo.contributions.interfaces.rest.transform.ContributionCommandFromResourceAssembler;
import pe.kerolabs.pozzo.contributions.interfaces.rest.transform.ContributionResourceFromEntityAssembler;
import pe.kerolabs.pozzo.contributions.interfaces.rest.transform.VerifiedContributionResourceFromViewAssembler;
import pe.kerolabs.pozzo.iam.interfaces.acl.AuthenticatedMember;
import pe.kerolabs.pozzo.shared.application.result.ApplicationError;
import pe.kerolabs.pozzo.shared.interfaces.rest.resources.ErrorResource;
import pe.kerolabs.pozzo.shared.interfaces.rest.transform.ErrorResponseAssembler;
import pe.kerolabs.pozzo.shared.interfaces.rest.transform.ResponseEntityAssembler;
import pe.kerolabs.pozzo.shared.interfaces.rest.transform.UploadedImageTypes;

import java.io.IOException;
import java.util.UUID;

/**
 * Registration and review of contributions: with a receipt by the member, in cash or as a coverage
 * by the organizer, and the organizer's review of the receipts that did not match.
 */
@RestController
@RequestMapping(value = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Contributions", description = "Registration and review of contributions")
public class ContributionsController {

    private final ContributionCommandService contributionCommandService;
    private final ContributionQueryService contributionQueryService;
    private final VerifiedContributionLinkBuilder linkBuilder;

    public ContributionsController(ContributionCommandService contributionCommandService,
                                   ContributionQueryService contributionQueryService,
                                   VerifiedContributionLinkBuilder linkBuilder) {
        this.contributionCommandService = contributionCommandService;
        this.contributionQueryService = contributionQueryService;
        this.linkBuilder = linkBuilder;
    }

    /**
     * Registers a member's regular contribution for a specific period with receipt information.
     * Automatically validates if the details match; otherwise flags as inconsistent for organizer review.
     *
     * @param member the authenticated member registering their contribution
     * @param periodId the identifier of the period
     * @param resource payload containing payment proof details (amount, reference, date, payment method)
     * @return 201 Created with contribution details, or error status
     */
    @PostMapping("/periods/{periodId}/contributions")
    @Operation(summary = "Register my contribution",
            description = "With the data read from the receipt. A receipt that matches the amount, the recipient "
                    + "and the cutoff date is validated at once; otherwise it waits for the organizer.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Registered: VALIDATED or INCONSISTENT",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "404", description = "The period does not exist or the requester is not a member",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "409", description = "The receipt was already used in the group",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422",
                    description = "Already settled, waiting for review, or the period no longer accepts contributions",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> registerContribution(@AuthenticationPrincipal AuthenticatedMember member,
                                                  @PathVariable UUID periodId,
                                                  @Valid @RequestBody RegisterContributionResource resource) {
        var result = contributionCommandService.handle(
                ContributionCommandFromResourceAssembler.toCommandFromResource(periodId, member.accountId(), resource));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.CREATED);
    }

    /**
     * Registers a direct cash contribution on behalf of any group member.
     * Only permitted for the group organizer.
     *
     * @param member the authenticated organizer
     * @param periodId the identifier of the period
     * @param resource payload containing contributor identifier and payment details
     * @return 201 Created with contribution details, or error status
     */
    @PostMapping("/periods/{periodId}/contributions/cash")
    @Operation(summary = "Register a cash contribution",
            description = "Only the organizer, for any member. An amount other than what the member owes is "
                    + "registered only with differenceConfirmed set to true.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Registered and validated",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "403", description = "The requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "Already settled, or a different amount not confirmed",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> registerCash(@AuthenticationPrincipal AuthenticatedMember member,
                                          @PathVariable UUID periodId,
                                          @Valid @RequestBody RegisterCashContributionResource resource) {
        var result = contributionCommandService.handle(
                ContributionCommandFromResourceAssembler.toCommandFromResource(periodId, member.accountId(), resource));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.CREATED);
    }

    /**
     * Registers a coverage payment where one member covers the payment for another member.
     * Only permitted for the group organizer.
     *
     * @param member the authenticated organizer
     * @param periodId the identifier of the period
     * @param resource payload containing covering member and covered member identifiers
     * @return 201 Created with contribution details, or error status
     */
    @PostMapping("/periods/{periodId}/contributions/coverage")
    @Operation(summary = "Register a coverage",
            description = "Only the organizer: a member puts the money of another member, who then owes it.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Coverage registered",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "403", description = "The requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "Already settled, or a member covering themselves",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> registerCoverage(@AuthenticationPrincipal AuthenticatedMember member,
                                              @PathVariable UUID periodId,
                                              @Valid @RequestBody RegisterCoverageResource resource) {
        var result = contributionCommandService.handle(
                ContributionCommandFromResourceAssembler.toCommandFromResource(periodId, member.accountId(), resource));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.CREATED);
    }

    /**
     * Reviews a pending or inconsistent contribution to approve or reject it.
     * Only permitted for the group organizer.
     *
     * @param member the authenticated organizer
     * @param contributionId the identifier of the contribution being reviewed
     * @param resource review decision (approve or reject with reason)
     * @return 200 OK with updated contribution status
     */
    @PatchMapping("/contributions/{contributionId}/review")
    @Operation(summary = "Review a contribution",
            description = "Only the organizer. Approving settles the member's contribution; rejecting lets the "
                    + "member register it again.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reviewed",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "403", description = "The requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "404", description = "The contribution does not exist",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "The contribution is not under review",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> reviewContribution(@AuthenticationPrincipal AuthenticatedMember member,
                                                @PathVariable UUID contributionId,
                                                @Valid @RequestBody ReviewContributionResource resource) {
        var result = contributionCommandService.handle(ContributionCommandFromResourceAssembler
                .toCommandFromResource(contributionId, member.accountId(), resource));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.OK);
    }

    @PostMapping("/contributions/{contributionId}/review/reopen")
    @Operation(summary = "Review a contribution again",
            description = "Only the organizer. Takes back an approval or a rejection while the pot of the period is "
                    + "not delivered: the contribution waits for review again, an approval stops settling what the "
                    + "member owed and the member is told.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Back under review",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "403", description = "The requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "404", description = "The contribution does not exist",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "It was not reviewed, the pot was delivered or the member "
                    + "already replaced the rejected receipt",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> reopenReview(@AuthenticationPrincipal AuthenticatedMember member,
                                          @PathVariable UUID contributionId) {
        var result = contributionCommandService.handle(new ReopenReviewCommand(contributionId, member.accountId()));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.OK);
    }

    /**
     * Attaches an image file of the payment receipt to an existing contribution.
     * Only permitted for the member who registered the contribution.
     *
     * @param member the authenticated member who created the contribution
     * @param contributionId the identifier of the contribution
     * @param image multipart binary image file (JPEG, PNG, WebP up to 2MB)
     * @return 200 OK with updated contribution details
     * @throws IOException if binary reading of the uploaded image fails
     */
    @PutMapping(value = "/contributions/{contributionId}/receipt-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Keep the image of my receipt",
            description = "Stores a JPEG, PNG or WebP image of up to 2 MB in a private storage, so the member and "
                    + "the organizer can see it later. Only the member who registered the contribution.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Image kept",
                    content = @Content(schema = @Schema(implementation = ContributionResource.class))),
            @ApiResponse(responseCode = "400", description = "Not an image, or too large",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "404", description = "The contribution does not exist or is not the requester's",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "The contribution was not made by transfer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "503", description = "The receipt storage did not answer or is not configured",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> attachReceiptImage(@AuthenticationPrincipal AuthenticatedMember member,
                                                @PathVariable UUID contributionId,
                                                @RequestPart("image") MultipartFile image) throws IOException {
        var content = image.getBytes();
        var result = contributionCommandService.handle(new AttachReceiptImageCommand(
                contributionId, member.accountId(), content, UploadedImageTypes.typeOf(content)));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> toResource(contribution, member), HttpStatus.OK);
    }

    /**
     * Retrieves a temporary signed URL to view a stored receipt image.
     * Accessible by the contributing member or the group organizer.
     *
     * @param member the authenticated member making the request
     * @param contributionId the identifier of the contribution
     * @return 200 OK with temporary signed URL and expiration timestamp
     */
    @GetMapping("/contributions/{contributionId}/receipt-image")
    @Operation(summary = "See the image of a receipt",
            description = "A signed link that works for 15 minutes. Only the member the contribution counts for "
                    + "and the organizer.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Temporary link",
                    content = @Content(schema = @Schema(implementation = ReceiptImageResource.class))),
            @ApiResponse(responseCode = "404", description = "No image, or the requester may not see it",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "503", description = "The receipt storage did not answer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> getReceiptImage(@AuthenticationPrincipal AuthenticatedMember member,
                                             @PathVariable UUID contributionId) {
        return contributionQueryService.handle(new GetReceiptImageQuery(contributionId, member.accountId()))
                .<ResponseEntity<?>>map(link -> ResponseEntity.ok(new ReceiptImageResource(link.url(), link.expiresAt())))
                .orElseGet(() -> ErrorResponseAssembler.toErrorResponseFromApplicationError(
                        ApplicationError.notFound("ReceiptImage", contributionId.toString())));
    }

    @PostMapping("/contributions/{contributionId}/share")
    @Operation(summary = "Share a contribution",
            description = "Gives a public link that proves the contribution was registered. It is the same link "
                    + "every time and does not expire. Only for a contribution that counts for the pot, and only "
                    + "the member it counts for or the organizer.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Link of the contribution",
                    content = @Content(schema = @Schema(implementation = ContributionShareLinkResource.class))),
            @ApiResponse(responseCode = "404", description = "The contribution does not exist or the requester may not "
                    + "share it",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class))),
            @ApiResponse(responseCode = "422", description = "The contribution does not count for the pot",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> shareContribution(@AuthenticationPrincipal AuthenticatedMember member,
                                               @PathVariable UUID contributionId) {
        var result = contributionCommandService.handle(new ShareContributionCommand(contributionId,
                member.accountId()));
        return ResponseEntityAssembler.toResponseEntityFromResult(result, contribution -> {
            var token = contribution.getVerificationToken();
            return new ContributionShareLinkResource(token.value(), linkBuilder.linkFor(token));
        }, HttpStatus.OK);
    }

    @GetMapping("/contributions/shared/{token}")
    @Operation(summary = "Verify a shared contribution",
            description = "Public: shows the group, the member, the period and the amount of a contribution shared "
                    + "with a link, without the receipt image.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Contribution registered in Pozzo",
                    content = @Content(schema = @Schema(implementation = VerifiedContributionResource.class))),
            @ApiResponse(responseCode = "404", description = "The link points to nothing",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> getSharedContribution(@PathVariable String token) {
        return contributionQueryService.handle(new GetVerifiedContributionQuery(token))
                .<ResponseEntity<?>>map(view -> ResponseEntity.ok(
                        VerifiedContributionResourceFromViewAssembler.toResourceFromView(view)))
                .orElseGet(() -> ErrorResponseAssembler.toErrorResponseFromApplicationError(
                        ApplicationError.notFound("SharedContribution", token)));
    }

    /**
     * Lists all contributions pending review for a given period.
     * Only permitted for the group organizer.
     *
     * @param member the authenticated organizer
     * @param periodId the identifier of the period
     * @return list of contributions waiting for organizer review
     */
    @GetMapping("/periods/{periodId}/contributions/pending-review")
    @Operation(summary = "List the contributions to review", description = "Only the organizer.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Contributions waiting for review",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = ContributionResource.class)))),
            @ApiResponse(responseCode = "404", description = "The period does not exist or the requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> getPendingReviews(@AuthenticationPrincipal AuthenticatedMember member,
                                                @PathVariable UUID periodId) {
        return contributionQueryService.handle(new GetPendingReviewsQuery(periodId, member.accountId()))
                .<ResponseEntity<?>>map(view -> ResponseEntity.ok(view.contributions().stream()
                        .map(contribution -> ContributionResourceFromEntityAssembler.toResourceFromEntity(
                                contribution, view.cycle()))
                        .toList()))
                .orElseGet(() -> ErrorResponseAssembler.toErrorResponseFromApplicationError(
                        ApplicationError.notFound("Period", periodId.toString())));
    }

    @GetMapping("/periods/{periodId}/contributions/reviewed")
    @Operation(summary = "List the contributions already reviewed",
            description = "Only the organizer. The approved or rejected ones that can still be reviewed again.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reviewed contributions",
                    content = @Content(array = @ArraySchema(schema = @Schema(implementation = ContributionResource.class)))),
            @ApiResponse(responseCode = "404", description = "The period does not exist or the requester is not the organizer",
                    content = @Content(schema = @Schema(implementation = ErrorResource.class)))
    })
    public ResponseEntity<?> getReviewed(@AuthenticationPrincipal AuthenticatedMember member,
                                         @PathVariable UUID periodId) {
        return contributionQueryService.handle(new GetReviewedContributionsQuery(periodId, member.accountId()))
                .<ResponseEntity<?>>map(view -> ResponseEntity.ok(view.contributions().stream()
                        .map(contribution -> ContributionResourceFromEntityAssembler.toResourceFromEntity(
                                contribution, view.cycle()))
                        .toList()))
                .orElseGet(() -> ErrorResponseAssembler.toErrorResponseFromApplicationError(
                        ApplicationError.notFound("Period", periodId.toString())));
    }

    private ContributionResource toResource(Contribution contribution, AuthenticatedMember member) {
        var cycle = contributionQueryService.handle(new GetCycleByIdQuery(contribution.getCycleId(), member.accountId()))
                .orElseThrow();
        return ContributionResourceFromEntityAssembler.toResourceFromEntity(contribution, cycle);
    }
}
