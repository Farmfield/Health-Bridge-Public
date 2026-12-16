package se.farmfield.healthbridge;

import java.util.UUID;

final class Meal {
    final String id, name;
    final int kcal, mealType;
    final Double carbs, fat, protein, fiber, sugar;

    Meal(String id, int kcal, int mealType, String name, Double carbs, Double fat, Double protein, Double fiber) {
        this(id,kcal,mealType,name,carbs,fat,protein,fiber,null);
    }
    Meal(String id, int kcal, int mealType, String name, Double carbs, Double fat, Double protein, Double fiber, Double sugar) {
        if (id == null || !id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new IllegalArgumentException("Invalid entry ID");
        UUID.fromString(id);
        if (kcal < 1 || kcal > 10000 || mealType < 1 || mealType > 7) throw new IllegalArgumentException("Invalid meal values");
        if (name == null || name.isBlank() || name.length() > 80) throw new IllegalArgumentException("Invalid food name");
        for (Double value : new Double[]{carbs, fat, protein, fiber, sugar})
            if (value != null && (!Double.isFinite(value) || value < 0 || value > 2000)) throw new IllegalArgumentException("Invalid nutrients");
        this.id = id; this.kcal = kcal; this.mealType = mealType; this.name = name;
        this.carbs = carbs; this.fat = fat; this.protein = protein; this.fiber = fiber; this.sugar=sugar;
    }

    int healthMealType() {
        return switch (mealType) { case 1 -> 1; case 3 -> 2; case 5 -> 3; case 2, 4, 6 -> 4; default -> 0; };
    }

    String fingerprint() {
        // Preserve the exact fingerprint of pending meals sent by older watch apps.
        return kcal + ":" + mealType + ":" + name + ":" + carbs + ":" + fat + ":" + protein + ":" + fiber + (sugar==null?"":":sugar="+sugar);
    }
}
