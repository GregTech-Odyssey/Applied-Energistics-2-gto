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

import appeng.api.stacks.AEKey;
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
    private SubmitButton submitButton;
    private StatusDisplay statusDisplay;
    @Nullable
    private Request boundRequest;
    @Nullable
    private AEKey boundKey;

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
        stateBox = new StateBox(x, y, style, this::stateBoxChanged);
        host.addSubWidget(f("request_state_{}", index), stateBox, subWidgets);

        amountField = new NumberField(x + 38, y, "amount", style,
                this::submit);
        host.addSubWidget(f("request_amount_{}", index), amountField, subWidgets);

        batchField = new NumberField(x + 92, y, "batch", style,
                this::submit);
        host.addSubWidget(f("request_batch_{}", index), batchField, subWidgets);

        submitButton = new SubmitButton(x + 146, y, style, this::submit);
        host.addSubWidget(f("request_submit_{}", index), submitButton, subWidgets);

        statusDisplay = new StatusDisplay(x + 39, y + 15, () -> isInactive(boundRequest));
        host.addSubWidget(f("request_status_{}", index), statusDisplay, subWidgets);
    }

    public void hide() {
        if (!stateBox.visible) {
            return;
        }
        clearRowFocus();
        boundRequest = null;
        boundKey = null;
        subWidgets.values().forEach(w -> w.visible = false);
    }

    public void applyRequest(Request request) {
        var key = request.getKey();
        var status = request.getClientStatus();
        if (boundRequest != request || boundKey != key) {
            clearRowFocus();
            boundRequest = request;
            boundKey = key;
            subWidgets.values().forEach(w -> w.visible = true);
            amountField.adjustToType(key);
            batchField.adjustToType(key);
        }
        stateBox.setSelected(request.getState());
        statusDisplay.setStatus(status);
        boolean editable = !status.locksRequest();
        if (submitButton.active != editable) {
            if (!editable) {
                clearRowFocus();
            }
            amountField.setEditable(editable);
            batchField.setEditable(editable);
            submitButton.active = editable;
        }
        if (amountField.isFocused() || batchField.isFocused()) {
            return;
        }
        amountField.setLongValue(request.getAmount());
        batchField.setLongValue(request.getBatch());
    }

    private void clearRowFocus() {
        host.clearFocus(amountField);
        host.clearFocus(batchField);
        host.clearFocus(stateBox);
        host.clearFocus(submitButton);
    }

    private void stateBoxChanged() {
        var request = boundRequest;
        if (request == null || request != host.getTargetRequest(index) || request.getKey() != boundKey) {
            return;
        }
        var newState = stateBox.isSelected();
        request.updateState(newState); // prevent jittery animation before server information is received
        var requesterId = ((RequesterReference) request.getRequesterReference()).getRequesterId();
        Platform.sendRequestUpdate(requesterId, request.getIndex(), newState);
    }

    private boolean submit() {
        var request = boundRequest;
        var amount = amountField.getLongValue();
        var batch = batchField.getLongValue();
        if (request == null || request != host.getTargetRequest(index) || request.getKey() != boundKey
                || request.getClientStatus().locksRequest() || amount.isEmpty() || batch.isEmpty()) {
            return false;
        }
        var requesterId = ((RequesterReference) request.getRequesterReference()).getRequesterId();
        Platform.sendRequestUpdate(requesterId, request.getIndex(), amount.getAsLong(), batch.getAsLong());
        return true;
    }

    private boolean isInactive(@Nullable Request request) {
        return request == null || !request.isRequesting() || request.getAmount() == 0;
    }
}
