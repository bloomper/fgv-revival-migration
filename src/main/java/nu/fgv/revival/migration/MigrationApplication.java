package nu.fgv.revival.migration;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

import java.nio.file.Path;
import java.util.List;

/**
 * The one-time migration of the guide, a Word document, into Nyuppsättning as its first draft.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class MigrationApplication {

    static final String USAGE = """
            Usage:
              propose [<file.docx>] [--force]  read the Word document into work/guide.json, for a person to correct
              try                              check the proposal against Nyuppsättning without writing anything
                                               (work/results/guide-dry-run.json)
              apply                            build the guide's first draft from the proposal (work/results/guide.json)
              discard --confirm                remove the draft, e.g. one an apply left half built
            Then read the draft in Nyuppsättning, add the English text, and publish it (it becomes v1).""";

    static void main(final String[] args) {
        System.exit(SpringApplication.exit(SpringApplication.run(MigrationApplication.class, args)));
    }

    @Bean
    CommandLineRunner run(final Applier applier) {
        return args -> {
            final List<String> arguments = List.of(args);
            final String command = arguments.isEmpty() ? "" : arguments.getFirst();

            switch (command) {
                case "propose" -> {
                    final List<String> files = arguments.subList(1, arguments.size()).stream().filter(argument -> !argument.startsWith("--")).toList();

                    if (files.size() > 1) {
                        throw new IllegalArgumentException(USAGE);
                    }
                    applier.propose(files.isEmpty() ? null : Path.of(files.getFirst()), arguments.contains("--force"));
                }
                case "try" -> applier.apply(true);
                case "apply" -> applier.apply(false);
                case "discard" -> {
                    if (!arguments.contains("--confirm")) {
                        throw new IllegalArgumentException("discard removes the draft and every change made in it: discard --confirm");
                    }
                    applier.discard();
                }
                default -> System.err.println(USAGE);
            }
        };
    }
}
