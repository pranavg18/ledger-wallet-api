package com.ledgerwallet;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Entry point for the Ledger Wallet API. */
@SpringBootApplication
@EnableScheduling
public class LedgerWalletApplication {

  public static void main(String[] args) {
    SpringApplication.run(LedgerWalletApplication.class, args);
  }
}
