// 作者：mryt233
package cn.blockforge.orient.framework.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.ToIntFunction;

/** 按已测量高度顺序分页，不拆条目、不解释条目内容。 */
public final class PagePourer {
    private PagePourer() {}

    /** 适用于原列表 {@link List#subList(int, int)} 的半开区间。 */
    public record Page(int fromInclusive, int toExclusive) {}

    /**
     * 按输入顺序返回不可变的非空页面切片。超高条目独占一页；零高条目不消耗预算。
     * 高度提取器对每条恰调用一次，页内额外间距由调用方计入高度。
     * @throws IllegalArgumentException 如果页高不为正，或存在负条目高度
     */
    public static <T> List<Page> paginate(List<T> items, ToIntFunction<? super T> height, int pageHeight) {
        if (pageHeight <= 0) throw new IllegalArgumentException("page height must be positive");
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(height, "height");
        List<Page> pages = new ArrayList<>();
        int start = 0;
        int used = 0;
        int index = 0;
        for (T item : items) {
            int next = height.applyAsInt(item);
            if (next < 0) throw new IllegalArgumentException("negative item height at index " + index);
            if (next > pageHeight) {
                if (start < index) pages.add(new Page(start, index));
                pages.add(new Page(index, index + 1));
                start = index + 1;
                used = 0;
            } else {
                if (next > pageHeight - used) {
                    pages.add(new Page(start, index));
                    start = index;
                    used = 0;
                }
                used += next;
            }
            index++;
        }
        if (start < index) pages.add(new Page(start, index));
        return List.copyOf(pages);
    }
}
