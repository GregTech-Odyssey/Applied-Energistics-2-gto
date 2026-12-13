package com.almostreliable.merequester.client.widgets;

import static com.almostreliable.merequester.Utils.f;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.almostreliable.merequester.client.abstraction.RequestDisplay;
import com.almostreliable.merequester.client.abstraction.RequesterReference;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.Requests.Request;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.client.gui.style.ScreenStyle;

@OnlyIn(Dist.CLIENT)
public class RequestWidget {

    private final RequestDisplay host;
    private final int index;
    private final int x;
    private final int y;
    private final ScreenStyle style;
    private final Map<String, AbstractWidget> subWidgets;

    private StateBox stateBox;
    private NumberField amountField;
    private NumberField batchField;
    private StatusDisplay statusDisplay;

    public RequestWidget(RequestDisplay host, int index, int x, int y, ScreenStyle style) {
        this.host = host;
        this.index = index;
        this.x = x;
        this.y = y;
        this.style = style;
        this.subWidgets = new HashMap<>();
    }

    /**
     * Has to be called from a {@link RequestDisplay} implementation before the super call to the init method.
     * <p>
     * This removes all sub-widgets from the widget container so the super init doesn't throw an error because the
     * widgets are styleless.
     *
     * @param widgetContainer the widget container
     */
    public void preInit(Map<String, AbstractWidget> widgetContainer) {
        subWidgets.forEach(widgetContainer::remove);
    }

    /**
     * Has to be called from a {@link RequestDisplay} implementation after the super call to the init method.
     * <p>
     * This adds all sub-widgets to the widget container manually so no style is required. This is necessary because the
     * widgets are styleless.
     */
    public void postInit() {
        stateBox = new StateBox(x, y, style, () -> stateBoxChanged(host.getTargetRequest(index)));
        host.addSubWidget(f("request_state_{}", index), stateBox, subWidgets);

        amountField = new NumberField(x + 38, y, "amount", style,
                this::submit);
        host.addSubWidget(f("request_amount_{}", index), amountField, subWidgets);

        batchField = new NumberField(x + 92, y, "batch", style,
                this::submit);
        host.addSubWidget(f("request_batch_{}", index), batchField, subWidgets);

        var submitButton = new SubmitButton(x + 146, y, style, this::submit);
        host.addSubWidget(f("request_submit_{}", index), submitButton, subWidgets);

        statusDisplay = new StatusDisplay(x + 39, y + 15, () -> isInactive(host.getTargetRequest(index)));
        host.addSubWidget(f("request_status_{}", index), statusDisplay, subWidgets);
    }

    public void hide() {
        subWidgets.values().forEach(w -> w.visible = false);
    }

    public void applyRequest(Request request) {
        subWidgets.values().forEach(w -> w.visible = true);
        stateBox.setSelected(request.getState());
        var status = request.getClientStatus();
        statusDisplay.setStatus(status);
        amountField.adjustToType(request.getKey());
        batchField.adjustToType(request.getKey());
        if (status.locksRequest()) {
            amountField.setEditable(false);
            batchField.setEditable(false);
        } else {
            amountField.setEditable(true);
            batchField.setEditable(true);
        }
        if (amountField.isFocused() || batchField.isFocused())
            return;
        amountField.setLongValue(request.getAmount());
        batchField.setLongValue(request.getBatch());
    }

    private void stateBoxChanged(@Nullable Request request) {
        if (request == null)
            return;
        var newState = stateBox.isSelected();
        request.updateState(newState); // prevent jittery animation before server information is received
        var requesterId = ((RequesterReference) request.getRequesterReference()).getRequesterId();
        Platform.sendRequestUpdate(requesterId, request.getIndex(), newState);
    }

    private boolean submit() {
        var request = host.getTargetRequest(index);
        var amount = amountField.getLongValue();
        var batch = batchField.getLongValue();
        if (request == null || amount.isEmpty() || batch.isEmpty())
            return false;
        var requesterId = ((RequesterReference) request.getRequesterReference()).getRequesterId();
        Platform.sendRequestUpdate(requesterId, request.getIndex(), amount.getAsLong(), batch.getAsLong());
        return true;
    }

    private boolean isInactive(@Nullable Request request) {
        return request == null || !request.isRequesting() || request.getAmount() == 0;
    }
}
