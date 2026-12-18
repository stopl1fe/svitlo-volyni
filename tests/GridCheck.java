package ua.volyn.svitlo;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;

public final class GridCheck {
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException("Pass a Volynoblenergo 1750 × 2250 schedule PNG");
        }
        for (String file : args) {
            BufferedImage image = ImageIO.read(new File(file));
            long[] groups = GridParser.parse(image.getWidth(), image.getHeight(), image::getRGB);
            require(Arrays.stream(groups).allMatch(value -> value >= 0), "Expected all 12 groups");
            Schedule.Day day = new Schedule.Day(LocalDate.of(2026, 12, 10), file, groups);
            for (int group = 0; group < groups.length; group++) {
                System.out.print(Schedule.groupName(group) + " ");
                for (Schedule.Window period : day.windows(group)) {
                    System.out.print(period.period() + "  ");
                }
                System.out.println();
            }
            int color = image.getRGB(206, 448);
            image.setRGB(206, 448, 0xffcc4400);
            long[] changed = GridParser.parse(image.getWidth(), image.getHeight(), image::getRGB);
            require(changed[0] == -1, "An unsupported color must invalidate its group");
            image.setRGB(206, 448, color);
            image.setRGB(174, 448, color);
            try {
                GridParser.parse(image.getWidth(), image.getHeight(), image::getRGB);
                throw new AssertionError("A missing grid line should be rejected");
            } catch (IOException expected) {
                // Expected when a publisher changes the schedule template.
            }
        }
        LocalDate day = LocalDate.of(2026, 12, 10);
        long[] first = new long[12];
        long[] second = new long[12];
        first[0] = 1L << 47;
        second[0] = 3L;
        Schedule joined = new Schedule(day, 0,
                List.of(new Schedule.Day(day, "/one.png", first), new Schedule.Day(day.plusDays(1), "/two.png", second)));
        List<Schedule.Window> windows = joined.windows(0);
        require(windows.size() == 1 && windows.get(0).end - windows.get(0).start == 90 * 60_000L,
                "An outage crossing midnight should produce one reminder");
        System.out.println("PASS");
    }

    private static void require(boolean passed, String message) {
        if (!passed) {
            throw new AssertionError(message);
        }
    }
}
