package com.stocksync.stocksync;

import org.springframework.boot.SpringApplication;

public class TestStocksyncApplication {

	public static void main(String[] args) {
		SpringApplication.from(StocksyncApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
