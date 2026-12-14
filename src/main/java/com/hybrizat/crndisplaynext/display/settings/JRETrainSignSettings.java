package com.hybrizat.crndisplaynext.display.settings;

import de.mrjulsen.crn.block.display.properties.BasicDisplaySettings;
import de.mrjulsen.crn.block.display.properties.IDisplaySettings;
import de.mrjulsen.crn.block.display.properties.components.IShowDoNotBoardText;
import de.mrjulsen.crn.block.display.properties.components.IShowLineColorSetting;
import de.mrjulsen.crn.client.gui.widgets.create.CreateItemPicker;
import de.mrjulsen.crn.client.gui.widgets.create.CreateScrollNumberInput;
import de.mrjulsen.crn.client.gui.widgets.modular.GuiBuilderContext;
import de.mrjulsen.mcdragonlib.client.gui.widgets.components.DLCycleButton;
import de.mrjulsen.mcdragonlib.client.gui.widgets.components.DLNumberPicker;
import de.mrjulsen.mcdragonlib.client.gui.widgets.layout.FlowLayout;
import de.mrjulsen.mcdragonlib.util.DLColor;
import de.mrjulsen.mcdragonlib.util.TextUtils;
import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

public abstract class JRETrainSignSettings extends BasicDisplaySettings
    implements IShowLineColorSetting, IShowDoNotBoardText {

    public enum Preset { CUSTOM, CHUO, COMMUTER, LOOP }
    public enum Left { AUTO, CATEGORY, LINE, TRAIN, HIDDEN }
    public enum Main { DESTINATION, LINE, ALTERNATE, DIRECTION, LOOP, LINE_ONLY }
    public enum Next { OFF, ALWAYS, STOPPED, MOVING }

    public record Layout(Left left, Main main, Next next) {}

    private static final String KEY = "gui.crndisplaynext.sign.";
    private final String prefix;
    private final boolean side;
    private boolean showColor = true;
    private boolean doNotBoard = true;
    private Preset preset = Preset.CUSTOM;
    private int seconds = 4;
    protected Left left = Left.AUTO;
    protected Main main = Main.DESTINATION;
    protected Next next;

    protected JRETrainSignSettings(boolean side) {
        this.side = side;
        prefix = side ? "JRESide_" : "JREFront_";
        next = side ? Next.ALWAYS : Next.OFF;
        backColor = DLColor.fromInt(0xFF000000);
    }

    public Layout layout() {
        return switch (preset) {
            case CUSTOM -> new Layout(left, main, next);
            case CHUO -> new Layout(Left.AUTO, Main.DESTINATION, side ? Next.STOPPED : Next.OFF);
            case COMMUTER -> new Layout(Left.AUTO, Main.ALTERNATE, side ? Next.STOPPED : Next.OFF);
            case LOOP -> new Layout(Left.HIDDEN, Main.LOOP, Next.OFF);
        };
    }

    public int intervalSeconds() { return seconds; }
    @Override public boolean showLineColor() { return showColor; }
    @Override public void setShowLineColor(boolean value) { showColor = value; }
    @Override public boolean showDoNotBoardText() { return doNotBoard; }
    @Override public void setShowDoNotBoardText(boolean value) { doNotBoard = value; }

    @Override
    public void buildGui(GuiBuilderContext context) {
        super.buildGui(context);
        buildShowLineColorGui(context);
        buildShowDoNotBoardTextGui(context);
        picker(context, "preset", List.of(Preset.values()), preset, value -> {
            if (value == preset) return;
            if (preset == Preset.CUSTOM) {
                context.container().removeLine(KEY + "left");
                context.container().removeLine(KEY + "main");
                if (side) context.container().removeLine(KEY + "next");
            }
            preset = value;
            if (preset == Preset.CUSTOM) buildCustom(context);
        });

        var interval = new CreateScrollNumberInput(0, 0, 38);
        interval.title.set(TextUtils.translate(KEY + "interval"));
        interval.hint.set(TextUtils.translate(KEY + "interval.description"));
        interval.min.set(2D);
        interval.max.set(10D);
        interval.value.set((double) seconds);
        interval.addEventListener(DLNumberPicker.ValueChangedEvent.class, (s, e) -> {
            seconds = Math.clamp((int) e.value(), 2, 10);
            return false;
        });
        context.container().addLine(KEY + "interval").addComponent(interval);
        if (preset == Preset.CUSTOM) buildCustom(context);
    }

    private void buildCustom(GuiBuilderContext context) {
        picker(context, "left", List.of(Left.values()), left, value -> left = value);
        List<Main> modes = side ? List.of(Main.values())
            : List.of(Main.DESTINATION, Main.LINE, Main.ALTERNATE, Main.DIRECTION, Main.LOOP);
        picker(context, "main", modes, main, value -> main = value);
        if (side) picker(context, "next", List.of(Next.values()), next, value -> next = value);
    }

    private static <T extends Enum<T>> void picker(GuiBuilderContext context, String name, List<T> items,
                                                   T selected, Consumer<T> setter) {
        String key = KEY + name;
        CreateItemPicker<T> picker = new CreateItemPicker<>(0, 0, 0);
        picker.renderArrow.set(true);
        picker.title.set(TextUtils.translate(key));
        picker.hint.set(TextUtils.translate(key + ".description"));
        picker.formatter.set(item -> item == null ? TextUtils.empty()
            : TextUtils.translate(key + "." + item.name().toLowerCase(Locale.ROOT)));
        picker.filter.set((item, query) -> picker.formatter.get().apply(item).getString()
            .toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)));
        picker.items.addAll(items);
        picker.layoutContraint.set(FlowLayout.FlowConstraint.FILL);
        picker.selectedItem.set(Optional.of(selected));
        picker.addEventListener(DLCycleButton.SelectedItemChanged.class, (s, e) -> {
            picker.selectedItem.get().ifPresent(setter);
            return false;
        });
        context.container().addLine(key).addComponent(picker);
    }

    @Override
    public void onChangeSettings(IDisplaySettings old) {
        super.onChangeSettings(old);
        copyShowLineColorSetting(old);
        copyShowDoNotBoardTextSetting(old);
        if (old instanceof JRETrainSignSettings sign && sign.side == side) {
            preset = sign.preset;
            seconds = sign.seconds;
            left = sign.left;
            main = sign.main;
            next = sign.next;
        }
    }

    @Override
    public void serializeNbt(CompoundTag nbt) {
        super.serializeNbt(nbt);
        nbt.putBoolean(prefix + "ShowColor", showColor);
        nbt.putBoolean(prefix + "DoNotBoard", doNotBoard);
        nbt.putString(prefix + "Preset", preset.name());
        nbt.putString(prefix + "Left", left.name());
        nbt.putString(prefix + "Main", main.name());
        nbt.putInt(prefix + "Seconds", seconds);
        if (side) nbt.putString(prefix + "Next", next.name());
    }

    @Override
    public void deserializeNbt(CompoundTag nbt) {
        super.deserializeNbt(nbt);
        showColor = !nbt.contains(prefix + "ShowColor") || nbt.getBoolean(prefix + "ShowColor");
        doNotBoard = !nbt.contains(prefix + "DoNotBoard") || nbt.getBoolean(prefix + "DoNotBoard");
        preset = readChoice(nbt, "Preset", Preset.CUSTOM);
        left = readChoice(nbt, "Left", Left.AUTO);
        main = readChoice(nbt, "Main", Main.DESTINATION);
        if (!side && main == Main.LINE_ONLY) main = Main.LINE;
        next = side ? readChoice(nbt, "Next", Next.ALWAYS) : Next.OFF;
        seconds = nbt.contains(prefix + "Seconds") ? Math.clamp(nbt.getInt(prefix + "Seconds"), 2, 10) : 4;
    }

    private <T extends Enum<T>> T readChoice(CompoundTag nbt, String name, T fallback) {
        String value = nbt.getString(prefix + name);
        for (T item : fallback.getDeclaringClass().getEnumConstants()) {
            if (item.name().equals(value)) return item;
        }
        return fallback;
    }
}
