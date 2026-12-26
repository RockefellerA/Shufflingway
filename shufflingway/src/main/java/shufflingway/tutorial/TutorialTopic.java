package shufflingway.tutorial;

import java.util.List;

/** One entry in the tutorial's contents: the board it starts from and the steps played on it. */
record TutorialTopic(String title, TutorialStage stage, List<TutorialStep> steps) {}
