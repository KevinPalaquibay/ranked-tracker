package com.kevinpalaquibay.rankedtracker.track;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kevinpalaquibay.rankedtracker.apex.ApexParser;
import com.kevinpalaquibay.rankedtracker.config.RtProperties;
import com.kevinpalaquibay.rankedtracker.domain.Snapshot;
import com.kevinpalaquibay.rankedtracker.store.PlayerRepository;
import com.kevinpalaquibay.rankedtracker.store.SnapshotRepository;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code rt.mode=import}: load the probe's {@code *_raw.jsonl} files into Postgres, rebuild every
 * session, game and guess from them, then exit. Safe to run any number of times: readings are
 * deduplicated by (player, time) and the rebuild starts from a clean slate.
 */
@Component
@ConditionalOnProperty(name = "rt.mode", havingValue = "import")
public class ImportRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ImportRunner.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProbeLine(String at, String player, String platform, JsonNode response) {}

    private final RtProperties props;
    private final JsonMapper mapper;
    private final ApexParser parser;
    private final PlayerRepository players;
    private final SnapshotRepository snapshots;
    private final ReplayService replay;
    private final ConfigurableApplicationContext context;

    public ImportRunner(RtProperties props, JsonMapper mapper, ApexParser parser, PlayerRepository players,
                        SnapshotRepository snapshots, ReplayService replay, ConfigurableApplicationContext context) {
        this.props = props;
        this.mapper = mapper;
        this.parser = parser;
        this.players = players;
        this.snapshots = snapshots;
        this.replay = replay;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (props.importDir() == null || props.importDir().isBlank()) {
            throw new IllegalStateException("set rt.import-dir to the folder holding the probe's *_raw.jsonl files");
        }
        Path dir = Path.of(props.importDir()).toAbsolutePath();
        List<Path> files;
        try (Stream<Path> list = Files.list(dir)) {
            files = list.filter(p -> p.getFileName().toString().endsWith("_raw.jsonl")).sorted().toList();
        }
        long read = 0;
        long inserted = 0;
        long skipped = 0;
        for (Path file : files) {
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    read++;
                    try {
                        ProbeLine p = mapper.readValue(line, ProbeLine.class);
                        String raw = mapper.writeValueAsString(p.response());
                        var at = OffsetDateTime.parse(p.at()).toInstant().truncatedTo(ChronoUnit.SECONDS);
                        Snapshot s = parser.parse(p.player(), at, raw);
                        long pid = players.upsert(p.player(), p.platform() == null ? "PS4" : p.platform());
                        if (snapshots.insert(pid, s, raw, "import")) {
                            inserted++;
                        }
                    } catch (ApexParser.ParseException | RuntimeException e) {
                        skipped++;
                        log.debug("skipped line in {}: {}", file.getFileName(), e.getMessage());
                    }
                }
            }
            log.info("read {}", file.getFileName());
        }
        log.info("import done: {} files, {} lines, {} new readings, {} skipped", files.size(), read, inserted, skipped);
        long replayed = replay.rebuildAll();
        log.info("replayed {} readings; sessions, games and guesses are rebuilt", replayed);
        System.exit(SpringApplication.exit(context, () -> 0));
    }
}
