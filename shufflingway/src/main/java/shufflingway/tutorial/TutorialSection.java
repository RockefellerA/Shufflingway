package shufflingway.tutorial;

import java.util.List;

/** A part of the tutorial's contents: its name, and the topics listed under it. */
record TutorialSection(String title, List<TutorialTopic> topics) {}
