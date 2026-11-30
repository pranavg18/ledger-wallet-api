package com.ledgerwallet.api;

import static com.ledgerwallet.api.ProblemType.INTERNAL_ERROR;
import static com.ledgerwallet.api.ProblemType.NOT_ACCEPTABLE;
import static com.ledgerwallet.api.ProblemType.UNSUPPORTED_MEDIA_TYPE;
import static com.ledgerwallet.api.ProblemType.USER_NOT_FOUND;
import static com.ledgerwallet.api.ProblemType.VALIDATION_FAILED;
import static com.ledgerwallet.api.ProblemType.WALLET_ALREADY_EXISTS;
import static com.ledgerwallet.api.ProblemType.WALLET_NOT_FOUND;

import com.ledgerwallet.service.WalletService;
import com.ledgerwallet.service.WalletService.StatementPage;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Wallets, balances and statements (FR-1.2 to FR-1.5). System accounts are 404 (FR-1.7). */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
public class WalletController {

  private final WalletService wallets;

  public WalletController(WalletService wallets) {
    this.wallets = wallets;
  }

  /**
   * Creates a zero-balance wallet: 201, 400 on an invalid or unsupported currency, 404 {@code
   * USER_NOT_FOUND}, 409 {@code WALLET_ALREADY_EXISTS} (FR-1.2, FR-1.3).
   */
  @PostMapping(path = "/users/{userId}/wallets", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @ProblemResponses({
    VALIDATION_FAILED,
    USER_NOT_FOUND,
    NOT_ACCEPTABLE,
    WALLET_ALREADY_EXISTS,
    UNSUPPORTED_MEDIA_TYPE,
    INTERNAL_ERROR
  })
  public WalletResponse create(
      @PathVariable UUID userId, @Valid @RequestBody CreateWalletRequest request) {
    return WalletResponse.of(wallets.createWallet(userId, request.currency()));
  }

  /** Returns a wallet and its cached balance (FR-1.4, NFR-PERF-3). */
  @GetMapping("/wallets/{walletId}")
  @ProblemResponses({VALIDATION_FAILED, WALLET_NOT_FOUND, NOT_ACCEPTABLE, INTERNAL_ERROR})
  public WalletResponse get(@PathVariable UUID walletId) {
    return WalletResponse.of(wallets.getWallet(walletId));
  }

  /** Returns a page of the wallet's entries, newest first (FR-1.5). */
  @GetMapping("/wallets/{walletId}/entries")
  @ProblemResponses({VALIDATION_FAILED, WALLET_NOT_FOUND, NOT_ACCEPTABLE, INTERNAL_ERROR})
  public EntryPageResponse entries(
      @PathVariable UUID walletId,
      @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
      @RequestParam(required = false) StatementCursor cursor) {
    long beforeSeq = cursor == null ? Long.MAX_VALUE : cursor.beforeSeq();
    StatementPage page = wallets.statement(walletId, beforeSeq, limit);
    return new EntryPageResponse(
        page.entries().stream()
            .map(row -> EntryResponse.of(row.entry(), false, row.createdAt()))
            .toList(),
        page.nextBeforeSeq().isPresent()
            ? new StatementCursor(page.nextBeforeSeq().getAsLong()).encode()
            : null);
  }
}
