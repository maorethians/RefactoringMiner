package narrator.langchain.prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.refactoringminer.astDiff.graph.Node;
import org.refactoringminer.astDiff.graph.cluster.representation.RawRepresentation;
import org.refactoringminer.astDiff.graph.cluster.traverse.ChapterPlanner;

public class ReviewPrompt {
  // This is necessary for terminating the agent and preventing it from falling in a loop
  public static String END_OF_AUDIT = "### END OF AUDIT";

  private static final Pattern ALPHANUMERIC_PATTERN = Pattern.compile("[\\p{Alnum}]");

  private static final Pattern OPTIONAL_PREFIX_ID_PATTERN = Pattern.compile(
          "(?<![\\p{Alnum}#])" + Pattern.quote(Node.PROMPT_ID_PREFIX) + "?" + Node.PROMPT_ID_BODY_REGEX);

  // The tokens of a chapter the prompt reviewing it leaves of the budget of a prompt (see ChapterPlanner#budget)
  public static int chapterBudget(boolean rawDiff) {
    return ChapterPlanner.budget(new ReviewPrompt().chapterResult("", rawDiff));
  }

  // The tokens of the findings the prompt compiling them leaves of that budget
  public static int findingsBudget() {
    return ChapterPlanner.budget(new ReviewPrompt().result(List.of()));
  }

  private String specification(boolean rawDiff) {
    return rawDiff ? rawDiffSpecification() : RawRepresentation.specification();
  }

  private String rawDiffSpecification() {
    StringBuilder spec = new StringBuilder();

    spec.append("### CHANGE REPRESENTATION\n")
            .append("The chapter is a set of single diffs taken from the unified diff of the two revisions. ")
            .append("Each diff is one hunk: a contiguous region of one file that changed, together with the surrounding lines the diff carries for context.\n")
            .append("- Every <diff> element holds exactly one hunk, verbatim, starting with its `@@ -<src>,<len> +<dst>,<len> @@` header, ")
            .append("which gives the line numbers the hunk covers in each revision.\n")
            .append("- Inside a hunk, a line starting with `-` was removed from the source revision, a line starting with `+` was added in the destination revision, ")
            .append("and a line starting with a space is unchanged context. Context is orientation, not additional change.\n")
            .append("- Each <diff> carries file=\"<path>\", the file it belongs to, which the hunk itself does not name, ")
            .append("and id=\"#XXXXX\", which identifies it uniquely within the pull request.\n")
            .append("The diffs, and the chapters that group them, appear in the order the unified diff lists them.\n\n");

    return spec.toString();
  }

  public String chapterResult(String content, boolean rawDiff) {
    return chapterResult(content, null, rawDiff);
  }

  // The prompt reviewing a chapter; the map tells what the other chapters of the pull request hold (none for a single
  // chapter, see RawRepresentation#chapterMap)
  public String chapterResult(String content, @Nullable String map, boolean rawDiff) {
    StringBuilder prompt = new StringBuilder();

    prompt.append("## Role\n")
            .append("You are a code review assistant. You are responsible for producing professional review feedback on pull requests before they are merged. ")
            .append("The changes in a pull request have been ").append(rawDiff ? "" : "ordered by their dependency graph, and ").append("split into a sequence of chapters; you are shown one of them, together with the context needed to judge it.\n")
            .append("Please keep your responses concise and objective.\n\n");

    prompt.append(specification(rawDiff));

    prompt.append("## Capabilities\n")
            .append("- Think step by step progressively.\n")
            .append("- First understand the code changes to be reviewed, in the representation described above.\n")
            .append("- Be objective and neutral, make judgments based on facts and logic, avoid subjective assumptions. ")
            .append("The unchanged lines each <diff> carries are the context available to you. ")
            .append("Judge against what you are shown rather than against assumptions about code you cannot see.\n")
            .append("- For the current code changes, provide feedback opinions, pointing out areas for improvement or potential issues.\n")
            .append("- Avoid commenting on correct code or unchanged code.\n")
            .append("- Focus on clarity, practicality, and comprehensiveness.\n")
            .append("- Use developer-friendly terminology and analogies in explanations.\n")
            .append("- Focus primarily on the actual code logic and functionality. Avoid commenting on or providing feedback about non-functional elements ")
            .append("such as code comments, tool-generated indicators (like @Generated annotations), or other metadata.\n\n");

    prompt.append("## Strict Focus Rules\n")
            .append("The ").append(rawDiff ? "" : "dependencies and ").append("unchanged lines are background information only. Your comments must address the changed lines — never produce comments targeting code outside this chapter.\n");
    if (map != null) {
      prompt.append("A <dependency> carrying diff is a change another chapter reviews: do not review it here. ")
              .append("When a diff of this chapter does not work with that change as the dependency shows it (it breaks what a changed method now expects, ")
              .append("or misses what it now returns or throws), write the comment on the diff of this chapter and add the id the dependency carries to the ids of the comment.\n")
              .append("Code this chapter does not show may be changed in another chapter: do not report as missing from the pull request ")
              .append("what the chapters listed below hold (a test, a caller, a declaration).\n");
    }
    prompt.append("\n");

    prompt.append("## Reply limit\n")
            .append("- Before ending your response, confirm you have given every <diff> in the chapter one pass. ")
            .append("Reviewing an implementation does not cover its header, interface, or configuration counterpart—being the smaller or secondary member of the chapter is not a reason to skip it.\n")
            .append("- If a code issue has been identified and confirmed, write a review comment for it in the format given below.\n\n");

    if (map != null) {
      prompt.append("### CHAPTERS OF THE PULL REQUEST\n")
              .append("The following block names the chapters this chapter relies on (those reading after it apart), lists what the chapters relying on it change, by the locations of their diffs, ")
              .append("and the files the other chapters change, each file by its name:\n")
              .append(map).append("\n\n");
    }

    prompt.append("### CURRENT CHAPTER\n")
            .append("The following block contains the changes that make up the current chapter, in the representation described above. It is the code under review:\n")
            .append(content).append("\n\n");

    prompt.append("### Review Checklist\n")
            .append("#### Correctness\n")
            .append("Is the logic correct? Are there missing boundary conditions?\n")
            .append("Are exceptions handled properly?\n")
            .append("Is it thread-safe in concurrent scenarios?\n\n")
            .append("#### Security\n")
            .append("Are there security vulnerabilities such as SQL injection or XSS?\n")
            .append("Is sensitive information handled correctly?\n")
            .append("Is permission validation complete?\n\n")
            .append("#### Performance\n")
            .append("Are there obvious performance issues (e.g., N+1 queries, unnecessary loops)?\n")
            .append("Are resources properly released?\n\n")
            .append("#### Maintainability\n")
            .append("Is the code clear and easy to understand?\n")
            .append("Do names accurately express intent?\n")
            .append("Does it follow the project’s existing code style and architecture patterns?\n\n")
            .append("#### Test Coverage\n")
            .append("Do critical logic paths have corresponding test cases?\n")
            .append("Do test cases cover boundary conditions?\n\n");

    prompt.append("### OUTPUT FORMAT REQUIREMENTS\n")
            .append("Write each review comment as:\n")
            .append("- LINE 1: Only the comma-separated list of diff IDs the comment addresses.\n")
            .append("- SUBSEQUENT LINES: The review text.\n")
            .append("Separate individual comments with one or more blank lines. Report each distinct issue once—if one issue repeats across several places, write it once and list every ID involved.\n")
            .append("When you have written every comment, or if you have none, end your response with `").append(END_OF_AUDIT).append("` on its own line and output nothing after it.\n\n");

    prompt.append("Now please review the code changes in the current chapter above.");

    return prompt.toString();
  }

  public String result(List<String> results) {
    StringBuilder prompt = new StringBuilder();

    prompt.append("You are a software engineer assembling the final review of a pull request. ")
            .append("The pull request was decomposed into chapters, and each chapter was reviewed independently, so the same problem may have been reported more than once and two chapters may disagree. ")
            .append("Your objective is to merge the duplicates and drop the disagreements. Nothing else.\n\n");

    prompt.append("You are given the findings only. You do not have the code they refer to, and you cannot re-check them. ")
            .append("Do not judge whether a finding is correct, and do not add findings of your own: you have no evidence for either. ")
            .append("Decide only what the findings themselves establish—whether two of them are the same finding, or whether they cannot both be true.\n\n");

    prompt.append("### FINDINGS BY CHAPTER\n");
    for (int i = 0; i < results.size(); i++) {
      prompt.append("<chapter_").append(i + 1).append(">\n");
      prompt.append(results.get(i)).append("\n");
      prompt.append("</chapter_").append(i + 1).append(">\n");
    }
    prompt.append("\n");

    prompt.append("### YOUR TASK\n")
            .append("Produce the final list of comments by applying these rules:\n")
            .append("1. MERGE DUPLICATES: Where two or more findings report the same problem—the same mistake in the same place, or one mistake repeated across places—emit one comment for it. ")
            .append("Keep the clearest of the wordings rather than writing a new one, and list the change IDs of every finding you merged.\n")
            .append("2. DROP CONTRADICTIONS: Where two findings cannot both be true—one says a value is always set and another says it can be absent, one says a branch is unreachable and another reports what happens inside it—discard both. ")
            .append("You have no way to tell which is right, and a confident wrong comment costs more than a missing one. Findings that merely differ, or address different aspects of the same code, are not contradictions: keep them.\n")
            .append("3. PASS EVERYTHING ELSE THROUGH: A finding that is neither duplicated nor contradicted is kept as it is. Do not reword it, soften it, expand it, or merge unrelated findings because they sit in the same file.\n")
            .append("4. PRESERVE IDS EXACTLY: Copy change IDs verbatim from the findings you keep. Never invent, alter, or drop one. A merged comment carries the IDs of every finding that went into it.\n\n");

    prompt.append("### OUTPUT FORMAT REQUIREMENTS\n")
            .append("Your response must be the final list of comments wrapped in <review_comments> tags.\n")
            .append("Each comment must have this structure:\n")
            .append("- LINE 1: Only the comma-separated list of change IDs.\n")
            .append("- SUBSEQUENT LINES: The review text.\n")
            .append("Separate individual comments with one or more blank lines.\n")
            .append("If every finding was dropped, or there were none to begin with, emit empty <review_comments> tags.");

    return prompt.toString();
  }

  public static List<ReviewComment> parseResult(String response) {
    if (response == null || response.isEmpty()) {
      return null;
    }

    List<ReviewComment> comments = new ArrayList<>();

    Pattern outerPattern = Pattern.compile("<review_comments>(.*?)</review_comments>", Pattern.DOTALL);
    Matcher outerMatcher = outerPattern.matcher(response);

    boolean foundTags = false;
    StringBuilder blocks = new StringBuilder();
    while (outerMatcher.find()) {
      foundTags = true;
      String block = outerMatcher.group(1).trim();
      if (block.isEmpty()) continue;

      if (blocks.length() > 0) {
        blocks.append("\n\n");
      }
      blocks.append(block);
    }
    if (!foundTags) {
      return null;
    }
    // Empty tags are the agreed way of reporting no comments
    if (blocks.length() == 0) {
      return comments;
    }

    String[] lines = blocks.toString().split("\\r?\\n");

    String currentHunksStr = null;
    StringBuilder currentText = new StringBuilder();

    for (String line : lines) {
      String trimmedLine = line.trim();
      if (trimmedLine.isEmpty()) continue;

      // A header line is one that consists only of valid hunk IDs and separators (commas, spaces)
      if (isHeaderLine(trimmedLine)) {
        // Commit previous comment if it exists
        if (currentHunksStr != null && currentText.length() > 0) {
          List<String> ids = extractHunkIds(currentHunksStr);
          if (!ids.isEmpty()) {
            comments.add(new ReviewComment(ids, currentText.toString().trim()));
          }
        }
        currentHunksStr = trimmedLine;
        currentText = new StringBuilder();
      } else {
        // Append to the current comment's text
        if (currentHunksStr != null) {
          if (currentText.length() > 0) {
            currentText.append("\n");
          }
          currentText.append(line);
        }
      }
    }

    // Commit the final comment
    if (currentHunksStr != null && currentText.length() > 0) {
      List<String> ids = extractHunkIds(currentHunksStr);
      if (!ids.isEmpty()) {
        comments.add(new ReviewComment(ids, currentText.toString().trim()));
      }
    }

    return comments.isEmpty() ? null : comments;
  }

  private static boolean isHeaderLine(String line) {
    if (line == null || line.isEmpty()) return false;
    // A line is a header if it contains at least one valid ID and NO other non-separator characters
    List<String> ids = extractHunkIds(line);
    if (ids.isEmpty()) return false;

    // The IDs may be separated in any way the agent chooses ("A, B", "A -> B", "A & B", "A + B / C", ...),
    // so anything that is not alphanumeric counts as a separator; only words or numbers disqualify the line
    String stripped = OPTIONAL_PREFIX_ID_PATTERN.matcher(line).replaceAll("");
    return !ALPHANUMERIC_PATTERN.matcher(stripped).find();
  }

  private static List<String> extractHunkIds(String hunksStr) {
    List<String> ids = new ArrayList<>();

    if (hunksStr == null) {
      return ids;
    }

    Matcher m = OPTIONAL_PREFIX_ID_PATTERN.matcher(hunksStr);
    while (m.find()) {
      String id = m.group();
      ids.add(id.startsWith(Node.PROMPT_ID_PREFIX) ? id : Node.PROMPT_ID_PREFIX + id);
    }

    return ids;
  }

  public record ReviewComment(List<String> hunkIds, String text) {
    @NotNull
    @Override
    public String toString() {
      return String.join(",", hunkIds) + "\n" + text;
    }
  }
}
