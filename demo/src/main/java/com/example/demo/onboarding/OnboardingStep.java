package com.example.demo.onboarding;

/** 新人導引的一個步驟。{@code dayFrom} 表示從到職第幾天起應該開始做。 */
public record OnboardingStep(int step, int dayFrom, String title, String description, String docRef) {}
