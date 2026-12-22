package dev.abandoned.aigame;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 애플리케이션 진입점. 스케줄링 활성화 (@Scheduled 작업 구동). */
@SpringBootApplication
@EnableScheduling
public class AiGameApplication {

	public static void main(String[] args) {
		SpringApplication.run(AiGameApplication.class, args);
	}

}
