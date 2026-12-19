package p; //14, 41, 14, 54

import java.util.function.Supplier;

public class A {
	private static int count;

	private static String get() {
		count++;
		return "V" + count;
	}

	public static void main(String[] args) {
		Supplier<String> s= () -> {
			String t= get() + get();
			return "A" + t;
		};
		System.out.println(s.get());
		System.out.println(count);
	}
}
